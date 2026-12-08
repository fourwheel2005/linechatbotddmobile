package com.example.linechatbotddmobile.service.line;

import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.linecorp.bot.messaging.model.FlexContainer;
import com.linecorp.bot.messaging.model.FlexMessage;
import com.linecorp.bot.messaging.model.ImageMessage;
import com.linecorp.bot.messaging.model.Message;
import com.linecorp.bot.messaging.model.StickerMessage;
import com.linecorp.bot.messaging.model.TextMessage;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import java.io.IOException;
import java.net.InetSocketAddress;
import java.net.ServerSocket;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.util.Base64;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;

/**
 * สำเนาข้อความที่บอทส่งให้ลูกค้า → ระบบแชทของร้าน (เพื่อให้แอดมินเห็นคำตอบของบอทในห้องแชท)
 * LINE ไม่ส่งข้อความขาออกของบอทไปที่ webhook ใด ๆ บอทจึงต้องส่งสำเนาเอง
 *
 * กติกาสำคัญที่สุด: การส่งสำเนา "ห้าม" ทำให้บอทตอบลูกค้าช้าลงหรือล้ม ไม่ว่าระบบแชทจะล่ม ช้า หรือปฏิเสธ
 */
class ChatMirrorTests {

    private static final String SECRET = "test-channel-secret";
    private static final ObjectMapper JSON = new ObjectMapper().configure(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES, false);

    record Hit(String body, String signature, String contentType) {
    }

    private HttpServer chat;
    private String url;
    private final List<Hit> hits = new CopyOnWriteArrayList<>();
    private volatile int status = 200;
    private volatile long delayMs = 0;
    private ChatMirror mirror;

    @BeforeEach
    void startChatSystem() throws Exception {
        chat = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        chat.createContext("/api/line/webhook/chat/key123/bot-messages", this::handle);
        chat.start();
        url = "http://127.0.0.1:" + chat.getAddress().getPort() + "/api/line/webhook/chat/key123/bot-messages";
    }

    @AfterEach
    void stop() {
        if (mirror != null) mirror.shutdown();
        chat.stop(0);
    }

    private void handle(HttpExchange ex) throws IOException {
        String body = new String(ex.getRequestBody().readAllBytes(), StandardCharsets.UTF_8);
        try {
            Thread.sleep(delayMs);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
        hits.add(new Hit(body, ex.getRequestHeaders().getFirst("X-Line-Signature"), ex.getRequestHeaders().getFirst("Content-Type")));
        ex.sendResponseHeaders(status, -1);
        ex.close();
    }

    private ChatMirror on(String target) {
        mirror = new ChatMirror(target, SECRET, JSON);
        return mirror;
    }

    private void awaitHits(int n) throws InterruptedException {
        long until = System.currentTimeMillis() + 5000;
        while (hits.size() < n && System.currentTimeMillis() < until) Thread.sleep(10);
        assertThat(hits).hasSize(n);
    }

    private static String sign(String body) throws Exception {
        Mac mac = Mac.getInstance("HmacSHA256");
        mac.init(new SecretKeySpec(SECRET.getBytes(StandardCharsets.UTF_8), "HmacSHA256"));
        return Base64.getEncoder().encodeToString(mac.doFinal(body.getBytes(StandardCharsets.UTF_8)));
    }

    private static List<Message> texts(String... texts) {
        return java.util.Arrays.stream(texts).map(t -> (Message) new TextMessage(t)).toList();
    }

    // ── เปิด/ปิด ──

    @Test
    void withoutAnAddress_theMirrorIsOff_andDoesNothing() throws Exception {
        for (String none : new String[]{null, "", "   "}) {
            ChatMirror off = new ChatMirror(none, SECRET, JSON);
            assertThat(off.enabled()).isFalse();
            off.pushed("U1", texts("สวัสดี"));
            off.replied("U1", "rt1", texts("สวัสดี"));
            off.shutdown();
        }
        assertThat(ChatMirror.off().enabled()).isFalse();
        Thread.sleep(150);
        assertThat(hits).isEmpty();
    }

    @Test
    void anAddressThatIsNotAWebAddress_orAMissingSecret_turnsTheMirrorOff_insteadOfBreakingTheBot() {
        for (String bad : new String[]{"not a url", "ftp://example.com/x", "http://", "/api/only-a-path"}) {
            ChatMirror m = new ChatMirror(bad, SECRET, JSON);
            assertThat(m.enabled()).as(bad).isFalse();
            assertThatCode(() -> m.pushed("U1", texts("x"))).doesNotThrowAnyException();
            m.shutdown();
        }
        ChatMirror noSecret = new ChatMirror(url, " ", JSON);
        assertThat(noSecret.enabled()).isFalse();
        noSecret.shutdown();
    }

    // ── เนื้อหาสำเนา ──

    @Test
    void pushToACustomer_isCopied_signedWithTheChannelSecret() throws Exception {
        on(url).pushed("Uabc123", texts("สวัสดีครับ 🙏", "รบกวนแจ้งรุ่นเครื่องครับ"));

        awaitHits(1);
        Hit hit = hits.get(0);
        assertThat(hit.signature()).isEqualTo(sign(hit.body()));
        assertThat(hit.contentType()).startsWith("application/json");
        JsonNode body = JSON.readTree(hit.body());
        assertThat(body.get("to").asText()).isEqualTo("Uabc123");
        assertThat(body.has("replyToken")).isFalse();
        assertThat(body.get("id").asText()).matches("[A-Za-z0-9._:-]{1,64}");
        assertThat(body.get("messages")).hasSize(2);
        assertThat(body.get("messages").get(0).get("type").asText()).isEqualTo("text");
        assertThat(body.get("messages").get(0).get("text").asText()).isEqualTo("สวัสดีครับ 🙏");
        assertThat(body.get("messages").get(1).get("text").asText()).isEqualTo("รบกวนแจ้งรุ่นเครื่องครับ");
    }

    @Test
    void replyToACustomer_isCopied_withTheCustomerAndTheReplyToken() throws Exception {
        on(url).replied("Uabc123", "reply-token-1", texts("ราคาเริ่มต้น 5,000 บาทครับ"));

        awaitHits(1);
        JsonNode body = JSON.readTree(hits.get(0).body());
        assertThat(body.get("to").asText()).isEqualTo("Uabc123");
        assertThat(body.get("replyToken").asText()).isEqualTo("reply-token-1");
        assertThat(body.get("messages").get(0).get("text").asText()).isEqualTo("ราคาเริ่มต้น 5,000 บาทครับ");
    }

    /**
     * รูปแบบที่ตกลงกับระบบแชท (ฝั่งรับมีเทสต์ที่ใช้ข้อความชุดเดียวกันนี้: ChatBotMirrorDbTest.exactlyWhatTheBotSends_isAccepted)
     * เปลี่ยนรูปแบบ = ต้องแก้ทั้งสองฝั่งพร้อมกัน
     */
    @Test
    void theCopy_hasExactlyTheAgreedShape() throws Exception {
        on(url).replied("Uabc123", "reply-token-1", List.of(
                new TextMessage("สวัสดีครับ 🙏"),
                new ImageMessage(URI.create("https://bot.example/a.jpg"), URI.create("https://bot.example/a.jpg")),
                new FlexMessage("ยินดีต้อนรับ", JSON.readValue("{\"type\":\"bubble\"}", FlexContainer.class))));

        awaitHits(1);
        String id = JSON.readTree(hits.get(0).body()).get("id").asText();
        assertThat(id).matches("[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}");
        // เทียบเป็นโครง JSON (ไม่ใช่ตัวอักษร): ตัวเขียน JSON เขียนอีโมจิเป็น \\uD83D\\uDE4F ซึ่งฝั่งรับอ่านกลับเป็นอีโมจิเดิม
        assertThat(JSON.readTree(hits.get(0).body().replace(id, "ID"))).isEqualTo(JSON.readTree("{\"id\":\"ID\",\"to\":\"Uabc123\",\"replyToken\":\"reply-token-1\","
                + "\"messages\":[{\"type\":\"text\",\"text\":\"สวัสดีครับ 🙏\"},"
                + "{\"type\":\"image\",\"originalContentUrl\":\"https://bot.example/a.jpg\",\"previewImageUrl\":\"https://bot.example/a.jpg\"},"
                + "{\"type\":\"flex\",\"altText\":\"ยินดีต้อนรับ\"}]}"));
        assertThat(hits.get(0).signature()).isEqualTo(sign(hits.get(0).body()));
    }

    @Test
    void everyCopyHasItsOwnId() throws Exception {
        on(url).pushed("U1", texts("ก"));
        mirror.pushed("U1", texts("ก"));

        awaitHits(2);
        assertThat(JSON.readTree(hits.get(0).body()).get("id").asText())
                .isNotEqualTo(JSON.readTree(hits.get(1).body()).get("id").asText());
    }

    @Test
    void pictures_carryTheirLinks_cards_carryOnlyTheirCaption() throws Exception {
        FlexContainer card = JSON.readValue("{\"type\":\"bubble\",\"body\":{\"type\":\"box\",\"layout\":\"vertical\",\"contents\":"
                + "[{\"type\":\"text\",\"text\":\"SECRET-CARD-BODY\"}]}}", FlexContainer.class);
        on(url).pushed("U1", List.of(
                new ImageMessage(URI.create("https://bot.example/a.jpg"), URI.create("https://bot.example/a-small.jpg")),
                new FlexMessage("ยินดีต้อนรับสู่ร้านทันใจ", card),
                new StickerMessage("446", "1988")));

        awaitHits(1);
        JsonNode messages = JSON.readTree(hits.get(0).body()).get("messages");
        assertThat(messages).hasSize(3);
        assertThat(messages.get(0).get("type").asText()).isEqualTo("image");
        assertThat(messages.get(0).get("originalContentUrl").asText()).isEqualTo("https://bot.example/a.jpg");
        assertThat(messages.get(0).get("previewImageUrl").asText()).isEqualTo("https://bot.example/a-small.jpg");
        assertThat(messages.get(1).get("type").asText()).isEqualTo("flex");
        assertThat(messages.get(1).get("altText").asText()).isEqualTo("ยินดีต้อนรับสู่ร้านทันใจ");
        assertThat(messages.get(1).has("contents")).isFalse();
        assertThat(messages.get(2).get("type").asText()).isEqualTo("sticker");
        assertThat(hits.get(0).body()).doesNotContain("SECRET-CARD-BODY");
    }

    // ── อะไรที่ไม่ส่ง ──

    @Test
    void messagesForAdminGroups_areNeverCopied() throws Exception {
        on(url).pushed("C4af4980629abcdef", texts("การ์ดอนุมัติ: ลูกค้า ก"));
        mirror.pushed("R4af4980629abcdef", texts("x"));
        mirror.pushed(null, texts("x"));
        mirror.pushed(" ", texts("x"));
        mirror.replied(null, "rt-of-a-group", texts("Group ID ของกลุ่มนี้คือ …"));
        mirror.replied("C4af4980629abcdef", "rt-of-a-group", texts("x"));
        mirror.pushed("U1", List.of());
        mirror.pushed("U1", null);

        mirror.pushed("U1", texts("ถึงลูกค้า"));
        awaitHits(1);
        Thread.sleep(150);
        assertThat(hits).hasSize(1);
        assertThat(JSON.readTree(hits.get(0).body()).get("to").asText()).isEqualTo("U1");
    }

    // ── ไม่กระทบบอท ──

    @Test
    void whenTheChatSystemIsDown_theBotIsNotHeldUp_andNothingIsThrown() throws Exception {
        int deadPort;
        try (ServerSocket s = new ServerSocket(0)) {
            deadPort = s.getLocalPort();
        }
        ChatMirror m = on("http://127.0.0.1:" + deadPort + "/api/line/webhook/chat/key123/bot-messages");

        long started = System.nanoTime();
        for (int i = 0; i < 50; i++) {
            m.pushed("U1", texts("ข้อความ " + i));
            m.replied("U1", "rt" + i, texts("ตอบ " + i));
        }
        long tookMs = (System.nanoTime() - started) / 1_000_000;

        assertThat(tookMs).as("100 สำเนาต้องไม่ถ่วงบอท").isLessThan(500);
    }

    @Test
    void whenTheChatSystemIsSlow_theBotIsNotHeldUp() throws Exception {
        delayMs = 400;
        ChatMirror m = on(url);

        long started = System.nanoTime();
        m.pushed("U1", texts("ก"));
        m.pushed("U1", texts("ข"));
        long tookMs = (System.nanoTime() - started) / 1_000_000;

        assertThat(tookMs).isLessThan(200);
        awaitHits(2);
    }

    @Test
    void whenTheChatSystemRefuses_theNextCopyStillGoesOut() throws Exception {
        status = 500;
        on(url).pushed("U1", texts("ครั้งแรก"));
        awaitHits(1);

        status = 200;
        mirror.pushed("U1", texts("ครั้งถัดไป"));
        awaitHits(2);
    }

    @Test
    void copiesArriveInTheOrderTheBotSentThem() throws Exception {
        on(url);
        for (int i = 0; i < 20; i++) mirror.pushed("U1", texts("ข้อความ " + i));

        awaitHits(20);
        for (int i = 0; i < 20; i++) {
            assertThat(JSON.readTree(hits.get(i).body()).get("messages").get(0).get("text").asText()).isEqualTo("ข้อความ " + i);
        }
    }

    @Test
    void whenCopiesPileUp_theOldestWaitingOnesAreKept_andTheBotStillIsNotHeldUp() throws Exception {
        delayMs = 150;
        on(url);

        long started = System.nanoTime();
        for (int i = 0; i < ChatMirror.QUEUE_SIZE + 50; i++) mirror.pushed("U1", texts("ข้อความ " + i));
        long tookMs = (System.nanoTime() - started) / 1_000_000;

        assertThat(tookMs).isLessThan(1000);
        awaitHits(2);
        assertThat(JSON.readTree(hits.get(0).body()).get("messages").get(0).get("text").asText()).isEqualTo("ข้อความ 0");
        assertThat(JSON.readTree(hits.get(1).body()).get("messages").get(0).get("text").asText()).isEqualTo("ข้อความ 1");
    }
}
