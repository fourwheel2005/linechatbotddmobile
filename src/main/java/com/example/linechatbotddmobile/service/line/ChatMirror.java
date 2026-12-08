package com.example.linechatbotddmobile.service.line;

import com.fasterxml.jackson.annotation.JsonTypeName;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.linecorp.bot.messaging.model.FlexMessage;
import com.linecorp.bot.messaging.model.ImageMessage;
import com.linecorp.bot.messaging.model.Message;
import com.linecorp.bot.messaging.model.TextMessage;
import jakarta.annotation.PreDestroy;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.Base64;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicLong;

/**
 * 🪞 ส่ง "สำเนา" ข้อความที่บอทส่งให้ลูกค้า ไปที่ระบบแชทของร้าน (ระบบสัญญา) — แอดมินจะได้เห็นคำตอบของบอทในห้องแชท
 *
 * <p>ทำไมต้องมี: LINE ส่งให้ webhook เฉพาะข้อความที่ "ลูกค้า" ส่งเข้ามา ข้อความที่บอทตอบออกไปไม่มีใครได้รับ
 * ระบบแชท (ซึ่งรับ webhook แล้วส่งต่อมาให้บอทนี้) จึงเห็นแต่ฝั่งลูกค้า
 *
 * <p>เปิดใช้: ตั้ง {@code CHAT_MIRROR_URL} = ที่อยู่ webhook ของบัญชีนี้ในระบบแชท ต่อท้ายด้วย {@code /bot-messages}
 * (ไม่ตั้ง = ปิด บอททำงานเหมือนเดิมทุกอย่าง) · ลงลายเซ็นด้วย channel secret ของ OA นี้ แบบเดียวกับที่ LINE ลงให้ webhook
 *
 * <p><b>กติกา: ห้ามกระทบการตอบลูกค้า</b> — เรียกหลัง LINE รับข้อความแล้วเท่านั้น ส่งบน thread แยก 1 ตัว (ลำดับจึงตรงกับที่ส่ง)
 * คิวเต็ม / ระบบแชทล่ม / ช้า / ปฏิเสธ = ทิ้งสำเนานั้นแล้วเขียน log ไม่ลองซ้ำ ไม่โยน exception
 *
 * <p>ส่งเฉพาะข้อความถึง "ลูกค้า" (userId ขึ้นต้นด้วย U) — การ์ด/ข้อความเข้ากลุ่มแอดมินไม่ส่ง · การ์ด flex ส่งแค่คำบรรยาย (altText)
 */
@Slf4j
@Component
public class ChatMirror {

    /** สำเนาที่รอส่งได้สูงสุด — เกินนี้ทิ้งตัวใหม่ (ระบบแชทน่าจะล่มอยู่) */
    static final int QUEUE_SIZE = 200;
    private static final Duration CONNECT_TIMEOUT = Duration.ofSeconds(3);
    private static final Duration REQUEST_TIMEOUT = Duration.ofSeconds(5);
    /** เขียน log ความล้มเหลวไม่ถี่กว่านี้ — ระบบแชทล่มนาน ๆ ไม่ควรท่วม log ของบอท */
    private static final long FAILURE_LOG_EVERY_MS = 60_000L;

    private final URI target;
    private final byte[] secret;
    private final ObjectMapper objectMapper;
    private final HttpClient http;
    private final ExecutorService sender;
    private final AtomicLong lastFailureLogAt = new AtomicLong();
    private final AtomicLong dropped = new AtomicLong();

    @Autowired
    public ChatMirror(@Value("${app.chat-mirror.url:}") String url,
                      @Value("${line.bot.channel-secret:}") String channelSecret,
                      ObjectMapper objectMapper) {
        this.objectMapper = objectMapper;
        this.target = parseTarget(url, channelSecret);
        this.secret = channelSecret == null ? new byte[0] : channelSecret.getBytes(StandardCharsets.UTF_8);
        if (target == null) {
            this.http = null;
            this.sender = null;
            return;
        }
        // HTTP/1.1: ส่งทีละคำขอบน thread เดียว ไม่ต้องใช้ HTTP/2 — เลี่ยงการขออัปเกรด (h2c) ที่ proxy บางตัวไม่รองรับ
        this.http = HttpClient.newBuilder().version(HttpClient.Version.HTTP_1_1).connectTimeout(CONNECT_TIMEOUT).build();
        this.sender = new ThreadPoolExecutor(1, 1, 0L, TimeUnit.MILLISECONDS, new ArrayBlockingQueue<>(QUEUE_SIZE), r -> {
            Thread t = new Thread(r, "chat-mirror");
            t.setDaemon(true);
            return t;
        });
        log.info("🪞 ส่งสำเนาข้อความของบอทไปที่ระบบแชท: เปิด ({})", target.getHost());
    }

    /** ตัวที่ปิดอยู่ — ใช้เป็นค่าเริ่มต้นของ service ที่ถูกสร้างเองในเทสต์ */
    public static ChatMirror off() {
        return new ChatMirror(null, null, null);
    }

    private static URI parseTarget(String url, String channelSecret) {
        if (url == null || url.isBlank()) return null;
        try {
            URI uri = URI.create(url.trim());
            String scheme = uri.getScheme();
            boolean web = "http".equalsIgnoreCase(scheme) || "https".equalsIgnoreCase(scheme);
            if (!web || uri.getHost() == null || uri.getHost().isBlank()) {
                log.error("❌ CHAT_MIRROR_URL ไม่ใช่ที่อยู่ http(s) ที่ใช้ได้ — ปิดการส่งสำเนา (บอททำงานปกติ)");
                return null;
            }
            if (channelSecret == null || channelSecret.isBlank()) {
                log.error("❌ ตั้ง CHAT_MIRROR_URL แต่ไม่มี channel secret สำหรับลงลายเซ็น — ปิดการส่งสำเนา (บอททำงานปกติ)");
                return null;
            }
            return uri;
        } catch (Exception e) {
            log.error("❌ CHAT_MIRROR_URL อ่านไม่ได้ — ปิดการส่งสำเนา (บอททำงานปกติ)");
            return null;
        }
    }

    public boolean enabled() {
        return target != null;
    }

    /** บอท push ข้อความสำเร็จแล้ว — {@code to} ที่ไม่ใช่ลูกค้า (กลุ่มแอดมิน) ไม่ส่งสำเนา */
    public void pushed(String to, List<Message> messages) {
        enqueue(to, null, messages);
    }

    /** บอทตอบลูกค้าด้วย reply token สำเร็จแล้ว — {@code customerUserId} = null (ตอบในกลุ่มแอดมิน) ไม่ส่งสำเนา */
    public void replied(String customerUserId, String replyToken, List<Message> messages) {
        enqueue(customerUserId, replyToken, messages);
    }

    private void enqueue(String customerUserId, String replyToken, List<Message> messages) {
        try {
            if (target == null || customerUserId == null || !customerUserId.startsWith("U")) return;
            if (messages == null || messages.isEmpty()) return;
            List<Message> copy = List.copyOf(messages);
            sender.execute(() -> send(customerUserId, replyToken, copy));
        } catch (RejectedExecutionException e) {
            long n = dropped.incrementAndGet();
            logFailure("คิวสำเนาเต็ม — ทิ้งสำเนา (สะสม " + n + " ชิ้น)");
        } catch (Exception e) {
            logFailure("เตรียมสำเนาไม่สำเร็จ: " + e);
        }
    }

    private void send(String customerUserId, String replyToken, List<Message> messages) {
        try {
            byte[] body = objectMapper.writeValueAsBytes(body(customerUserId, replyToken, messages));
            HttpRequest request = HttpRequest.newBuilder(target)
                    .timeout(REQUEST_TIMEOUT)
                    .header("Content-Type", "application/json; charset=utf-8")
                    .header("X-Line-Signature", sign(body))
                    .POST(HttpRequest.BodyPublishers.ofByteArray(body))
                    .build();
            HttpResponse<Void> response = http.send(request, HttpResponse.BodyHandlers.discarding());
            if (response.statusCode() / 100 != 2) {
                logFailure("ระบบแชทไม่รับสำเนา (HTTP " + response.statusCode() + ")");
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        } catch (Exception e) {
            logFailure("ส่งสำเนาไประบบแชทไม่สำเร็จ: " + e);
        }
    }

    private ObjectNode body(String customerUserId, String replyToken, List<Message> messages) {
        ObjectNode root = objectMapper.createObjectNode();
        root.put("id", UUID.randomUUID().toString());
        root.put("to", customerUserId);
        if (replyToken != null && !replyToken.isBlank()) root.put("replyToken", replyToken);
        ArrayNode list = root.putArray("messages");
        for (Message message : messages) list.add(node(message));
        return root;
    }

    /** ย่อ message ของ LINE เหลือเท่าที่ห้องแชทใช้แสดง — ไม่ส่งเนื้อการ์ด flex ทั้งใบ */
    private ObjectNode node(Message message) {
        ObjectNode node = objectMapper.createObjectNode();
        if (message instanceof TextMessage text) {
            node.put("type", "text");
            node.put("text", text.text());
        } else if (message instanceof ImageMessage image) {
            node.put("type", "image");
            node.put("originalContentUrl", String.valueOf(image.originalContentUrl()));
            node.put("previewImageUrl", String.valueOf(image.previewImageUrl()));
        } else if (message instanceof FlexMessage flex) {
            node.put("type", "flex");
            node.put("altText", flex.altText());
        } else {
            JsonTypeName name = message == null ? null : message.getClass().getAnnotation(JsonTypeName.class);
            node.put("type", name == null || name.value().isBlank() ? "other" : name.value());
        }
        return node;
    }

    private String sign(byte[] body) throws Exception {
        Mac mac = Mac.getInstance("HmacSHA256");
        mac.init(new SecretKeySpec(secret, "HmacSHA256"));
        return Base64.getEncoder().encodeToString(mac.doFinal(body));
    }

    private void logFailure(String what) {
        long now = System.currentTimeMillis();
        long last = lastFailureLogAt.get();
        if (now - last >= FAILURE_LOG_EVERY_MS && lastFailureLogAt.compareAndSet(last, now)) {
            log.warn("🪞 {} — บอทตอบลูกค้าตามปกติ (log นี้ออกไม่เกินนาทีละครั้ง)", what);
        }
    }

    @PreDestroy
    void shutdown() {
        if (sender != null) sender.shutdownNow();
    }
}
