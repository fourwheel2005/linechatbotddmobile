package com.example.linechatbotddmobile.service.line;

import com.example.linechatbotddmobile.config.BotProfile;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.linecorp.bot.messaging.client.MessagingApiClient;
import com.linecorp.bot.messaging.model.FlexMessage;
import com.linecorp.bot.messaging.model.ImageMessage;
import com.linecorp.bot.messaging.model.Message;
import com.linecorp.bot.messaging.model.PushMessageRequest;
import com.linecorp.bot.messaging.model.ReplyMessageRequest;
import com.linecorp.bot.messaging.model.TextMessage;
import com.linecorp.bot.messaging.model.FlexContainer;
import jakarta.annotation.PostConstruct;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.core.io.Resource;
import org.springframework.stereotype.Service;
import org.springframework.util.StreamUtils;

import java.io.InputStream;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.TimeUnit;

@Slf4j
@Service
@RequiredArgsConstructor
public class LineMessageService {

    private final MessagingApiClient messagingApiClient;
    private final ObjectMapper objectMapper;
    private final BotProfile botProfile;

    /** 🪞 ส่งสำเนาข้อความถึงลูกค้าให้ระบบแชทของร้าน — ปิดอยู่จนกว่าจะตั้ง CHAT_MIRROR_URL (ดู {@link ChatMirror}) */
    private ChatMirror chatMirror = ChatMirror.off();

    @org.springframework.beans.factory.annotation.Autowired(required = false)
    public void setChatMirror(ChatMirror chatMirror) {
        this.chatMirror = chatMirror != null ? chatMirror : ChatMirror.off();
    }

    // อ้างอิงไฟล์ JSON จากโฟลเดอร์ resources/flex/ (ตามภาพที่คุณแนบมา)
    @Value("classpath:flex/admin_approval_card.json")
    private Resource adminApprovalCardTemplate;

    @Value("classpath:flex/emergency_card.json")
    private Resource emergencyCardTemplate;

    // 🔒 การ์ดตรวจรูปรอบเครื่องของ "จำนำ iCloud" — แยกไฟล์/สีจากการ์ดผ่อนบอลลูน ให้แอดมินแยกออกทันทีที่เห็น
    @Value("classpath:flex/icloud_photo_check_card.json")
    private Resource icloudPhotoCheckCardTemplate;

    private String icloudPhotoCheckCardJsonCache;

    @Value("classpath:flex/success_card.json")
    private Resource successCardTemplate;

    private String successCardJsonCache;

    @Value("classpath:flex/welcome_card.json")
    private Resource welcomeCardTemplate;

    private String welcomeCardJsonCache;

    // 💱 การ์ดต้อนรับของ OA "ไอโฟนแลกเงิน" (BOT_PROFILE=exchange) — ปุ่มเดียว "ไอโฟนแลกเงิน" → คัดกรองผ่อนบอลลูน
    @Value("classpath:flex/welcome_card_exchange.json")
    private Resource welcomeCardExchangeTemplate;

    /**
     * กันการ์ดต้อนรับซ้ำ: ลูกค้าใหม่กดลิงก์จาก OA อื่น = เพิ่มเพื่อน (การ์ด 1) แล้วส่งข้อความเปิดการ์ด (การ์ด 2) ภายในไม่กี่วินาที
     * ส่งการ์ดให้คนเดิมซ้ำภายในช่วงนี้ = ข้าม (push กินโควตา และการ์ดซ้อนกันทำลูกค้างง)
     */
    static final long WELCOME_DEDUPE_MS = 30_000L;
    private final java.util.concurrent.ConcurrentHashMap<String, Long> lastWelcomeAt = new java.util.concurrent.ConcurrentHashMap<>();

    // 📱 ปุ่ม "ผ่อนบอลลูน" บนการ์ดต้อนรับ — เปิดอยู่ตามปกติ
    // ปิดชั่วคราว (เช่นระหว่างปรับปรุงบอลลูน): ตั้ง WELCOME_BALLOON_BUTTON_ENABLED=false แล้ว restart (ไม่ต้องแก้ JSON)
    // ปิดแค่ "ปุ่ม" เท่านั้น: ลูกค้าพิมพ์ "สนใจผ่อน" หรือกดปุ่มบนการ์ดเก่ายังเข้า flow บอลลูนได้ตามปกติ
    @Value("${app.welcome-card.balloon-button-enabled:true}")
    private boolean welcomeBalloonButtonEnabled;

    static final String BALLOON_BUTTON_TEXT = "สนใจผ่อนบอลลูน";

    // ตัวแปรสำหรับเก็บ Cache
    private String adminCardJsonCache;
    private String emergencyCardJsonCache;

    @PostConstruct
    public void initTemplates() {
        try {
            adminCardJsonCache = readResource(adminApprovalCardTemplate);
            emergencyCardJsonCache = readResource(emergencyCardTemplate);
            successCardJsonCache = readResource(successCardTemplate);
            // OA ไอโฟนแลกเงินใช้การ์ดของตัวเอง (มีแต่ปุ่มแลกเงิน) — สวิตช์ปุ่มบอลลูนของร้านทันใจไม่เกี่ยว
            welcomeCardJsonCache = botProfile.isExchange()
                    ? readResource(welcomeCardExchangeTemplate)
                    : welcomeBalloonButtonEnabled
                    ? readResource(welcomeCardTemplate)
                    : withoutBalloonButton(readResource(welcomeCardTemplate));
            icloudPhotoCheckCardJsonCache = readResource(icloudPhotoCheckCardTemplate);

            log.info("✅ โหลด Flex Message Templates เข้าหน่วยความจำสำเร็จ");
        } catch (Exception e) {
            log.error("❌ ไม่สามารถโหลด Flex Message Templates ได้: ", e);
        }
    }

    /** ตัดปุ่มที่ส่งข้อความ "สนใจผ่อนบอลลูน" ออกจาก footer ของการ์ดต้อนรับ (ปุ่มอื่นคงเดิม) */
    String withoutBalloonButton(String welcomeCardJson) throws java.io.IOException {
        com.fasterxml.jackson.databind.JsonNode card = objectMapper.readTree(welcomeCardJson);
        com.fasterxml.jackson.databind.JsonNode buttons = card.path("footer").path("contents");
        if (!(buttons instanceof com.fasterxml.jackson.databind.node.ArrayNode buttonArray)) {
            log.warn("⚠️ การ์ดต้อนรับไม่มี footer.contents — ไม่ได้ตัดปุ่มผ่อนบอลลูน");
            return welcomeCardJson;
        }
        boolean removed = false;
        for (int i = buttonArray.size() - 1; i >= 0; i--) {
            if (BALLOON_BUTTON_TEXT.equals(buttonArray.get(i).path("action").path("text").asText())) {
                buttonArray.remove(i);
                removed = true;
            }
        }
        if (!removed) log.warn("⚠️ ไม่พบปุ่ม '{}' ในการ์ดต้อนรับ — ไม่ได้ตัดอะไร", BALLOON_BUTTON_TEXT);
        return objectMapper.writeValueAsString(card);
    }

    private String readResource(Resource resource) throws java.io.IOException {
        try (InputStream is = resource.getInputStream()) {
            return StreamUtils.copyToString(is, StandardCharsets.UTF_8);
        }
    }


    public void sendAdminApprovalCard(String toGroupId, String serviceName, String serviceType, String customerDetails, String userId, String extraInfo) {
        try {
            // 👇 แก้ไขตรง .replace ให้ตรงกับไฟล์ JSON ของคุณเป๊ะๆ
            String finalJson = adminCardJsonCache
                    .replace("{{SERVICE_NAME}}", escapeJson(serviceName))
                    .replace("{{SERVICE_EN}}", escapeJson(serviceType))         // เปลี่ยนเป็น {{SERVICE_EN}}
                    .replace("{{CUSTOMER_NAME}}", escapeJson(customerDetails))  // เปลี่ยนเป็น {{CUSTOMER_NAME}}
                    .replace("{{USER_ID}}", escapeJson(userId))
                    .replace("{{DEVICE_MODEL}}", escapeJson(extraInfo));        // เปลี่ยนเป็น {{DEVICE_MODEL}}

            executePushMessage(toGroupId, "📝 มีเคสรออนุมัติ/ประเมินราคาใหม่", finalJson);
        } catch (Exception e) {
            log.error("❌ Error sendAdminApprovalCard: ", e);
            sendTextMessage(toGroupId, "📝 รออนุมัติ\nลูกค้า: " + customerDetails + "\n" + extraInfo);
        }
    }

    /**
     * 🔒📸 การ์ดให้แอดมินตรวจรูปรอบเครื่องของลูกค้า "จำนำ iCloud" (ปุ่ม ✅ รูปผ่าน / ❌ ไม่ผ่าน)
     * ปุ่มส่ง postback service=icloud เสมอ — LineWebhookController ใช้แยกว่าเป็นเคสจำนำ iCloud
     */
    public void sendIcloudPhotoCheckCard(String toGroupId, String customerName, String userId,
                                         String device, String province, String age) {
        try {
            String finalJson = fillIcloudPhotoCheckCard(customerName, userId, device, province, age);
            executePushMessage(toGroupId, "🔒 จำนำ iCloud: รอตรวจรูปรอบเครื่อง (ลูกค้า: " + customerName + ")", finalJson);
        } catch (Exception e) {
            log.error("❌ Error sendIcloudPhotoCheckCard: ", e);
            sendTextMessage(toGroupId, "🔒 จำนำ iCloud: รอตรวจรูปรอบเครื่อง\nลูกค้า: " + customerName
                    + "\nรุ่น: " + device + "\nจังหวัด: " + province + "\nอายุ: " + age
                    + "\n(การ์ดส่งไม่สำเร็จ รบกวนแอดมินเปิดแชทลูกค้าตรวจรูปเองครับ)");
        }
    }

    /** เติมข้อมูลลงการ์ดจำนำ iCloud — แยกออกมาให้เทสต์ตรวจ JSON ได้โดยไม่ต้องยิง LINE */
    String fillIcloudPhotoCheckCard(String customerName, String userId, String device, String province, String age) {
        return icloudPhotoCheckCardJsonCache
                .replace("{{CUSTOMER_NAME}}", escapeJson(customerName))
                .replace("{{USER_ID}}", escapeJson(userId))
                .replace("{{DEVICE}}", escapeJson(device))
                .replace("{{PROVINCE}}", escapeJson(province))
                .replace("{{AGE}}", escapeJson(age));
    }

    /**
     * 🎉 ส่งการ์ดแจ้งเตือนปิดการขาย (Success Flex)
     */
    public void sendSuccessCard(String toGroupId, String serviceName, String serviceEn, String customerName, String userId, String extraInfo) {
        try {
            String finalJson = successCardJsonCache
                    .replace("{{SERVICE_NAME}}", escapeJson(serviceName))
                    .replace("{{SERVICE_EN}}", escapeJson(serviceEn))
                    .replace("{{CUSTOMER_NAME}}", escapeJson(customerName))
                    .replace("{{USER_ID}}", escapeJson(userId))
                    .replace("{{EXTRA_INFO}}", escapeJsonKeepLines(extraInfo)); // สรุปยอดหลายบรรทัด อ่านง่ายในการ์ด

            executePushMessage(toGroupId, "🎉 ลูกค้ายืนยันจำนวนงวดแล้ว! (ลูกค้า: " + customerName + ")", finalJson);
        } catch (Exception e) {
            log.error("❌ Error sendSuccessCard: ", e);
            sendTextMessage(toGroupId, "🎉 ลูกค้ายืนยันการผ่อนแล้ว!\nลูกค้า: " + customerName + "\nรายละเอียด: " + extraInfo);
        }
    }

    /**
     * 🌟 ส่งการ์ดต้อนรับ (Welcome Flex) เมื่อมีคนแอดเพื่อนใหม่
     */
    public void sendWelcomeCard(String toUserId) {
        if (sentWelcomeRecently(toUserId)) {
            log.info("👋 ข้ามการ์ดต้อนรับซ้ำ (เพิ่งส่งให้ {} ไม่ถึง {} วิ)", toUserId, WELCOME_DEDUPE_MS / 1000);
            return;
        }
        try {
            // ในไฟล์ welcome_card*.json เราไม่ได้ใส่ตัวแปร {{...}} ไว้ เลยสามารถดึง Cache มาส่งได้เลย
            String finalJson = welcomeCardJsonCache;

            // ส่งเป็น Push Message ไปหาลูกค้าแบบ 1-on-1 (toUserId)
            executePushMessage(toUserId, botProfile.isExchange() ? "ยินดีต้อนรับสู่ ไอโฟนแลกเงิน 🙏✨" : "ยินดีต้อนรับสู่ ร้านทันใจ 🙏✨", finalJson);

        } catch (Exception e) {
            log.error("❌ Error sendWelcomeCard: ", e);
            // Fallback ถ้าการ์ดส่งไม่ได้ ให้ส่งเป็นข้อความธรรมดาแทน (ชี้ทางไปบริการเดียวกับบนการ์ด)
            sendTextMessage(toUserId, botProfile.isExchange()
                    ? "สวัสดีครับคุณลูกค้า 🙏✨\n" +
                      "ยินดีต้อนรับสู่ ไอโฟนแลกเงิน ใช้แค่บัตรประชาชนใบเดียว\n\n" +
                      "ลูกค้าสามารถพิมพ์คำว่า '" + BotProfile.EXCHANGE_BUTTON_TEXT + "' ส่งมาได้เลยนะครับ 👇"
                    : "สวัสดีครับคุณลูกค้า 🙏✨\n" +
                      "ยินดีต้อนรับสู่ ร้านทันใจ ผ่อนง่ายใช้แค่บัตรประชาชนใบเดียว\n\n" +
                      (welcomeBalloonButtonEnabled
                              ? "ลูกค้าสามารถพิมพ์คำว่า 'สนใจผ่อนบอลลูน' หรือ 'จำนำ iCloud' ส่งมาได้เลยนะครับ 👇"
                              : "ลูกค้าสามารถพิมพ์คำว่า 'จำนำ iCloud' ส่งมาได้เลยนะครับ 👇"));
        }
    }

    /** ส่งการ์ดต้อนรับให้คนนี้ไปแล้วภายใน WELCOME_DEDUPE_MS ไหม — ถ้าไม่ จดเวลาไว้ (atomic ต่อคน) */
    boolean sentWelcomeRecently(String toUserId) {
        long now = System.currentTimeMillis();
        if (lastWelcomeAt.size() > 10_000) lastWelcomeAt.values().removeIf(t -> now - t > WELCOME_DEDUPE_MS);
        boolean[] recent = {false};
        lastWelcomeAt.compute(toUserId, (k, prev) -> {
            if (prev != null && now - prev < WELCOME_DEDUPE_MS) {
                recent[0] = true;
                return prev;
            }
            return now;
        });
        return recent[0];
    }


    public void sendEmergencyCard(String toGroupId, String serviceName, String serviceEn, String customerName, String userId, String reason) {
        try {
            // แทนที่ตัวแปรให้ตรงกับ JSON
            String finalJson = emergencyCardJsonCache
                    .replace("{{SERVICE_NAME}}", escapeJson(serviceName))
                    .replace("{{SERVICE_EN}}", escapeJson(serviceEn))
                    .replace("{{CUSTOMER_NAME}}", escapeJson(customerName))
                    .replace("{{USER_ID}}", escapeJson(userId))
                    .replace("{{EXTRA_INFO}}", escapeJson(reason));

            executePushMessage(toGroupId, "🚨 ลูกค้าต้องการความช่วยเหลือ!", finalJson);
        } catch (Exception e) {
            log.error("❌ Error sendEmergencyCard: ", e);
            sendTextMessage(toGroupId, "🚨 แจ้งเตือนแอดมิน!\nลูกค้า: " + customerName + "\nสาเหตุ: " + reason);
        }
    }

    // =========================================================
    // Core Messaging Methods
    // =========================================================

    public void sendTextMessage(String toUserId, String text) {
        trySendTextMessage(toUserId, text);
    }

    /** @return true เฉพาะเมื่อ LINE ตอบรับ push จริง (เดิมคืน true ทันทีโดยไม่รอผล = ส่งไม่ผ่านก็ไม่รู้) */
    public boolean trySendTextMessage(String toUserId, String text) {
        return pushAndWait(toUserId, List.of(new TextMessage(text)), "ข้อความ");
    }

    /** ส่งข้อความหลายบับเบิลใน push เดียว (สูงสุด 5) — @return true เฉพาะเมื่อ LINE ตอบรับจริง */
    public boolean trySendTextMessages(String toUserId, List<String> texts) {
        List<Message> messages = texts.stream()
                .limit(5)
                .map(text -> (Message) new TextMessage(text))
                .toList();
        return pushAndWait(toUserId, messages, "ข้อความ " + messages.size() + " บับเบิล");
    }

    public void replyText(String replyToken, String text) {
        try {
            List<Message> messages = List.of(new TextMessage(text));
            messagingApiClient.replyMessage(new ReplyMessageRequest(replyToken, messages, false));
        } catch (Exception e) {
            log.error("❌ ไม่สามารถตอบกลับข้อความได้: ", e);
        }
    }

    private static final long LINE_PUSH_TIMEOUT_SEC = 5L;

    public void sendImage(String to, String imageUrl) {
        pushAndWait(to, List.of(new ImageMessage(URI.create(imageUrl), URI.create(imageUrl))), "รูปภาพ");
    }

    /**
     * 🖼️ ส่งรูปภาพหลายรูป "ในข้อความเดียว" (push เดียว) เพื่อให้รูปมาติดกัน/อยู่คู่กัน
     * LINE รองรับสูงสุด 5 message ต่อ 1 push — ถ้าเกินจะส่งแค่ 5 รูปแรก
     */
    public void sendImages(String to, List<String> imageUrls) {
        if (imageUrls == null || imageUrls.isEmpty()) return;
        List<Message> messages = imageUrls.stream()
                .limit(5)
                .map(url -> (Message) new ImageMessage(URI.create(url), URI.create(url)))
                .toList();
        pushAndWait(to, messages, "รูปภาพ " + messages.size() + " รูป");
    }

    /**
     * 💬🖼️ ส่ง "ข้อความ 1 ก้อน ตามด้วยรูป" ใน push เดียว — ลูกค้าเห็นข้อความก่อนแล้วรูปต่อท้ายเสมอ
     * (ถ้าส่งรูปด้วย push แยก แล้วตอบข้อความด้วย reply รูปจะมาถึงก่อนข้อความ)
     * push 1 ครั้งนับเป็น 1 ข้อความของโควตา LINE OA เท่ากับการส่งรูปอย่างเดียว
     *
     * @return true ถ้าส่งสำเร็จ — ถ้า false ผู้เรียกควรตอบข้อความทาง reply แทน ลูกค้าจะได้ไม่เงียบ
     */
    public boolean trySendTextWithImages(String to, String text, List<String> imageUrls) {
        List<Message> messages = new java.util.ArrayList<>();
        messages.add(new TextMessage(text));
        imageUrls.stream()
                .limit(4) // รวมข้อความแล้วไม่เกิน 5 message ต่อ push
                .map(url -> (Message) new ImageMessage(URI.create(url), URI.create(url)))
                .forEach(messages::add);
        return pushAndWait(to, messages, "ข้อความพร้อมรูป");
    }

    /**
     * 🚚 push แล้ว "รอผลจาก LINE" ทุกครั้ง — ถ้า LINE ไม่รับ จะ log สาเหตุจริงที่ LINE ตอบกลับมา
     * (เช่น HTTP 429 You have reached your monthly limit. = โควตาข้อความ push ของเดือนหมด)
     *
     * ⚠️ เดิมหลายจุด push แบบไม่รอผล → LINE ปฏิเสธก็ไม่มีใครรู้ ไม่มีแม้แต่บรรทัดเดียวใน log
     *    (อาการ "การ์ดแอดมินไม่ขึ้น / บอทไม่ส่งราคา" แต่ log เงียบ)
     */
    private boolean pushAndWait(String to, List<Message> messages, String what) {
        if (to == null || to.isBlank()) {
            // ส่วนใหญ่ = OA ไอโฟนแลกเงินยังไม่ได้ตั้ง ADMIN_MAIN_GROUP_ID (เชิญบอทเข้ากลุ่ม → บอทตอบเลขกลุ่มให้)
            log.error("❌ ไม่ได้ push [{}] — ไม่มีผู้รับ (ยังไม่ได้ตั้ง ADMIN_MAIN_GROUP_ID / ADMIN_PANIC_GROUP_ID ใน .env?)", what);
            return false;
        }
        try {
            messagingApiClient.pushMessage(UUID.randomUUID(), new PushMessageRequest(to, messages, false, null))
                    .get(LINE_PUSH_TIMEOUT_SEC, TimeUnit.SECONDS);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            log.error("❌ LINE push [{}] ถึง {} ถูกขัดจังหวะ", what, to);
            return false;
        } catch (Exception e) {
            log.error("❌ LINE ไม่รับ push [{}] ถึง {} → {}", what, to, LineApiErrors.describe(e));
            return false;
        }
        // LINE รับแล้ว — ส่งสำเนาให้ระบบแชท (อยู่นอก try ข้างบนโดยตั้งใจ: สำเนามีปัญหา ≠ ส่งไม่สำเร็จ ห้ามทำให้ผู้เรียกส่งซ้ำ)
        try {
            chatMirror.pushed(to, messages);
        } catch (RuntimeException e) {
            log.warn("🪞 ส่งสำเนา push ให้ระบบแชทไม่ได้: {}", e.toString());
        }
        return true;
    }

    // =========================================================
    // Private Helper Methods
    // =========================================================

    /**
     * ส่งการ์ด Flex แล้วรอผล — LINE ไม่รับ (เช่นโควตาหมด / การ์ดผิดรูปแบบ) จะโยน exception
     * ให้ผู้เรียกส่งข้อความสำรองแทน และมีบรรทัด log บอกสาเหตุเสมอ
     */
    private void executePushMessage(String groupId, String altText, String jsonPayload) throws Exception {
        FlexContainer flexContainer = objectMapper.readValue(jsonPayload, FlexContainer.class);
        FlexMessage flexMessage = new FlexMessage(altText, flexContainer);
        if (!pushAndWait(groupId, List.of(flexMessage), "การ์ด: " + altText)) {
            throw new IllegalStateException("LINE ไม่รับการ์ด: " + altText);
        }
    }

    /** เหมือน escapeJson แต่คงการขึ้นบรรทัดใหม่ไว้ (Flex text แสดง \n เป็นบรรทัดใหม่) */
    private String escapeJsonKeepLines(String input) {
        if (input == null || input.isBlank()) return "-";
        return input.replace("\\", "\\\\")
                .replace("\"", "\\\"")
                .replace("\r", "")
                .replace("\t", " ")
                .replace("\n", "\\n");
    }

    /**
     * 🛡️ ระบบความปลอดภัย (JSON Anti-Injection)
     */
    private String escapeJson(String input) {
        if (input == null || input.isBlank()) return "-";
        return input.replace("\\", "\\\\") // ต้องทำก่อน " ไม่งั้น backslash ที่เติมให้ " จะโดนซ้ำ
                .replace("\"", "\\\"")
                .replace("\n", " ")
                .replace("\r", "")
                .replace("\t", " ");
    }
}
