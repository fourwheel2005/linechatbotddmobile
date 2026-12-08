package com.example.linechatbotddmobile.controller; // ปรับให้ตรงกับ package ของคุณ

import com.example.linechatbotddmobile.config.BotProfile;
import com.example.linechatbotddmobile.entity.UserState;
import com.example.linechatbotddmobile.repository.UserStateRepository;
import com.example.linechatbotddmobile.service.line.ChatFlowManager; // ปรับให้ตรง
import com.example.linechatbotddmobile.service.line.UserConversationLockService;
import com.example.linechatbotddmobile.service.line.LineApiErrors;
import com.example.linechatbotddmobile.service.line.UserStateService;
import com.example.linechatbotddmobile.util.ChatReply;
import com.linecorp.bot.messaging.client.MessagingApiClient;
import com.linecorp.bot.messaging.model.Message;
import com.linecorp.bot.messaging.model.ReplyMessageRequest;
import com.linecorp.bot.messaging.model.TextMessage;
import com.linecorp.bot.spring.boot.handler.annotation.EventMapping;
import com.linecorp.bot.spring.boot.handler.annotation.LineMessageHandler;
import com.linecorp.bot.webhook.model.*;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;

import jakarta.annotation.PreDestroy;
import java.time.Instant;
import java.time.LocalDateTime;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;

@Slf4j
@RequiredArgsConstructor
@LineMessageHandler
public class LineWebhookController {

    private final ChatFlowManager chatFlowManager;
    private final MessagingApiClient messagingApiClient;
    private final UserStateRepository userStateRepository;
    private final com.example.linechatbotddmobile.service.line.LineMessageService lineMessageService;
    private final com.example.linechatbotddmobile.service.line.LineProfileService lineProfileService;
    private final com.example.linechatbotddmobile.service.line.WebhookIdempotencyService webhookIdempotencyService;
    private final UserStateService userStateService;
    private final UserConversationLockService conversationLockService;
    private final BotProfile botProfile;

    /** 🪞 ส่งสำเนาคำตอบถึงลูกค้าให้ระบบแชทของร้าน — ปิดอยู่จนกว่าจะตั้ง CHAT_MIRROR_URL */
    private com.example.linechatbotddmobile.service.line.ChatMirror chatMirror =
            com.example.linechatbotddmobile.service.line.ChatMirror.off();

    @org.springframework.beans.factory.annotation.Autowired(required = false)
    public void setChatMirror(com.example.linechatbotddmobile.service.line.ChatMirror chatMirror) {
        this.chatMirror = chatMirror != null ? chatMirror : com.example.linechatbotddmobile.service.line.ChatMirror.off();
    }

    // ตัวแปรสำหรับหน่วงเวลาการรับรูปภาพ
    private final ConcurrentHashMap<String, Instant> lastImageReceivedTime = new ConcurrentHashMap<>();

    // 🧵 Thread pool มีขอบเขตสำหรับ debounce รูปภาพ
    // แทน new Thread() ต่อรูป 1 ใบ (ป้องกัน thread/connection ระเบิดเมื่อลูกค้าส่งรูปรัวๆ)
    private static final int IMAGE_BATCH_POOL_SIZE = 4;
    private final ExecutorService imageBatchExecutor = Executors.newFixedThreadPool(
            IMAGE_BATCH_POOL_SIZE,
            runnable -> {
                Thread thread = new Thread(runnable, "image-batch-worker");
                thread.setDaemon(true);
                return thread;
            });

    // ⚡ Worker pool มีขอบเขต สำหรับประมวลผลข้อความ/พิกัดของลูกค้า (flow + AI)
    // เดิมงานหนักรันบน thread ของ webhook (Tomcat) โดยตรง → thread ถูกถือค้างตลอดช่วงรอ AI/DB
    // พอ traffic เยอะ thread หมด → webhook รับงานใหม่ไม่ได้ = บอท "ไม่เห็นการกดปุ่ม" จนต้อง restart
    // ย้ายมา pool แยกที่มี queue → คืน 200 ให้ LINE ทันที, thread ของ webhook ว่างเสมอ
    // ขนาด max = 20 ให้สอดคล้องกับ Hikari pool (20) เพราะแต่ละงานยืม DB connection แค่สั้นๆ ตอนแตะ DB
    private static final int MSG_POOL_CORE = 8;
    private static final int MSG_POOL_MAX = 20;
    private static final int MSG_QUEUE_CAPACITY = 200;
    private final ExecutorService messageProcessingExecutor = new ThreadPoolExecutor(
            MSG_POOL_CORE, MSG_POOL_MAX, 60L, TimeUnit.SECONDS,
            new LinkedBlockingQueue<>(MSG_QUEUE_CAPACITY),
            runnable -> {
                Thread thread = new Thread(runnable, "msg-worker");
                thread.setDaemon(true);
                return thread;
            },
            // งานล้น (queue เต็ม + thread เต็ม) → ให้ thread ที่เรียกรันเองเป็น backpressure แทนการทิ้งงานลูกค้า
            new ThreadPoolExecutor.CallerRunsPolicy());

    @PreDestroy
    void shutdownExecutors() {
        imageBatchExecutor.shutdown();
        messageProcessingExecutor.shutdown();
    }

    // เวลาในการรอรับรูปต่อเนื่อง (กันลูกค้าส่งรูปหลายใบติด)
    private static final long IMAGE_BATCH_WAIT_MS = 3000L;
    private static final long IMAGE_BATCH_THRESHOLD_MS = 2500L;

    // โค้ดบริการที่อยู่ใน postback ของการ์ด (service=...) — ต้องตรงกับ toServiceCode
    private static final java.time.ZoneId BANGKOK_ZONE = java.time.ZoneId.of("Asia/Bangkok");
    private static final String BALLOON_CODE = "balloon";
    private static final String ICLOUD_CODE = "icloud";
    private static final java.util.Set<String> APPROVE_ACTIONS = java.util.Set.of("approve", "approve_doc", "approve_credit");
    private static final java.util.Set<String> REJECT_ACTIONS = java.util.Set.of("reject", "reject_credit");

    // ต่อท้ายข้อความตอบแอดมินในกลุ่ม เมื่อ push หาลูกค้าไม่ผ่าน (มักเป็นเพราะโควตาข้อความ push ของเดือนหมด)
    // แนบข้อความที่บอทตั้งใจส่งไว้ให้ แอดมินคัดลอกไปส่งเองได้ทันที (เช่นตารางราคาผ่อน)
    static final String CUSTOMER_PUSH_FAILED_NOTICE =
            "\n\n⚠️ แต่ส่งข้อความหาลูกค้าไม่สำเร็จ (LINE ไม่รับ — มักเป็นเพราะโควตาข้อความ push ของเดือนหมด)"
                    + "\nรบกวนแอดมินส่งข้อความนี้ให้ลูกค้าเองนะครับ 👇\n\n";

    private static final String PHOTO_REJECTED_CUSTOMER_MESSAGE =
            "ต้องขออภัยด้วยนะครับ 🙏 จากการตรวจสอบรูปภาพ สภาพเครื่องยังไม่ตรงตามเงื่อนไขการรับเครื่องของทางร้านครับ หากมีข้อสงสัยสอบถามแอดมินเพิ่มเติมได้เลยครับ";

    // บริการตั้งต้น — ใช้เติมกลับตอนแอดมินคืนบอทให้ลูกค้าที่ serviceName หาย
    // (ลูกค้าจำนำ iCloud มี serviceName ติดอยู่เสมอ จึงกลับเข้า flow จำนำ iCloud ของตัวเองได้ถูก)
    private static final String BALLOON_SERVICE = "ผ่อนบอลลูน";

    // ==========================================
    // 🎉 รับ Event ลูกค้า Add Friend ใหม่
    // ==========================================
    @EventMapping
    public void handleFollowEvent(FollowEvent event) {
        if (!webhookIdempotencyService.markAsProcessed(event.webhookEventId())) {
            return;
        }
        String lineUserId = event.source().userId();
        log.info("🎉 มีลูกค้าแอดเพื่อนใหม่: {}", lineUserId);

        // ยิง Flex Message ต้อนรับไปหาลูกค้า
        lineMessageService.sendWelcomeCard(lineUserId);
    }

    // ==========================================
    // 🏠 บอทถูกเชิญเข้ากลุ่ม → ตอบเลขกลุ่มให้ทันที (เอาไปใส่ ADMIN_MAIN_GROUP_ID / ADMIN_PANIC_GROUP_ID ใน .env)
    // reply ฟรี ไม่กินโควตา · ห้องแชทหลายคน (room) ไม่มี groupId → ไม่ตอบ
    // ==========================================
    @EventMapping
    public void handleJoinEvent(JoinEvent event) {
        if (!webhookIdempotencyService.markAsProcessed(event.webhookEventId())) {
            return;
        }
        if (event.source() instanceof GroupSource groupSource) {
            log.info("🏠 บอทถูกเชิญเข้ากลุ่ม: {}", groupSource.groupId());
            reply(new ReplyMessageRequest(event.replyToken(),
                    List.of(new TextMessage("สวัสดีครับ 👋 บอทเข้ากลุ่มเรียบร้อย\n\n" + groupIdMessage(groupSource.groupId()))), false));
        }
    }

    /** ข้อความบอกเลขกลุ่ม + บอกว่าเอาไปใส่ตัวแปรไหน (ใช้ทั้งตอนเข้ากลุ่ม และคำสั่ง /groupid) */
    String groupIdMessage(String groupId) {
        String status = groupId.equals(botProfile.mainGroupId()) ? "\n\n✅ กลุ่มนี้คือกลุ่มแอดมินหลักของบอทอยู่แล้ว"
                : groupId.equals(botProfile.panicGroupId()) ? "\n\n✅ กลุ่มนี้คือกลุ่มเคสลูกค้าขอคุยกับแอดมินอยู่แล้ว"
                : "";
        return "Group ID ของกลุ่มนี้คือ:\n" + groupId
                + "\n\nนำไปใส่ใน .env แล้ว restart บอท:"
                + "\n• กลุ่มรับการ์ดอนุมัติ/แจ้งเตือน → ADMIN_MAIN_GROUP_ID=" + groupId
                + "\n• (ไม่บังคับ) กลุ่มเคสลูกค้าขอคุยกับแอดมิน → ADMIN_PANIC_GROUP_ID=" + groupId
                + status;
    }

    // ==========================================
    // 👋 รับ Event ลูกค้า Unfollow / Block บอท
    // ==========================================
    @EventMapping
    public void handleUnfollowEvent(UnfollowEvent event) {
        if (!webhookIdempotencyService.markAsProcessed(event.webhookEventId())) {
            return;
        }
        log.info("👋 ลูกค้า unfollow/block บอท: userId={}", event.source().userId());
        // ไม่ต้องตอบกลับ — replyToken จะใช้ไม่ได้อยู่แล้วเพราะลูกค้าบล็อกแล้ว
    }

    // ==========================================
    // 🛡️ Catch-all สำหรับ event อื่นๆ ที่ LINE อาจเพิ่มในอนาคต
    // (กัน UnsupportedOperationException ทำให้ LINE retry 4 ครั้ง)
    // ==========================================
    @EventMapping
    public void handleDefaultEvent(Event event) {
        log.info("ℹ️ ได้รับ event ที่ยังไม่ได้จัดการ: type={}, eventId={}",
                event.getClass().getSimpleName(),
                event.webhookEventId());
    }

    // ==========================================
    // ✉️ & 📸 รับ Event ข้อความและรูปภาพ
    // ==========================================
    @EventMapping
    public void handleMessageEvent(MessageEvent event) {
        if (!webhookIdempotencyService.markAsProcessed(event.webhookEventId())) {
            return;
        }
        String replyToken = event.replyToken();
        String lineUserId = event.source().userId();

        // 🛑 1. ดักข้อความจาก Group / Room (บอทไม่อ่าน ไม่ตอบในกลุ่ม)
        if (event.source() instanceof com.linecorp.bot.webhook.model.GroupSource groupSource) {
            if (event.message() instanceof TextMessageContent txtMsg && txtMsg.text().trim().equalsIgnoreCase("/groupid")) {
                String groupId = groupSource.groupId();
                log.info("🎯 มีการเรียกดู Group ID: {}", groupId);
                reply(new ReplyMessageRequest(replyToken, List.of(new TextMessage(groupIdMessage(groupId))), false));
            } else {
                log.info("🤫 ได้รับข้อความจากกลุ่มแอดมิน บอทจะไม่อ่านและไม่ตอบกลับ");
            }
            return;
        } else if (event.source() instanceof com.linecorp.bot.webhook.model.RoomSource) {
            return;
        }

        // ==========================================
        // 2. กรณีลูกค้าส่ง "ข้อความตัวอักษร"
        // ==========================================
        if (event.message() instanceof TextMessageContent textMessageContent) {
            final String userMessage = textMessageContent.text().trim();
            log.info("📩 ได้รับข้อความจากลูกค้า [{}]: {}", lineUserId, userMessage);

            // ⚡ โยนงานหนัก (flow + AI) เข้า worker pool — ไม่บล็อก thread ของ webhook
            // คืน 200 ให้ LINE ทันที กัน thread ของ Tomcat ถูกถือค้างระหว่างรอ AI/DB
            messageProcessingExecutor.submit(() ->
                    handleCustomerTextMessage(lineUserId, userMessage, replyToken));
        }

        // ==========================================
        // 3. กรณีลูกค้าส่ง "รูปภาพ"
        // ==========================================
        else if (event.message() instanceof ImageMessageContent) {
            lastImageReceivedTime.put(lineUserId, Instant.now());
            log.info("📸 ได้รับรูปภาพจาก userId: {} -> หน่วงเวลา 3 วิ", lineUserId);

            imageBatchExecutor.submit(() -> {
                try {
                    Thread.sleep(IMAGE_BATCH_WAIT_MS);

                    Instant lastTime = lastImageReceivedTime.get(lineUserId);
                    if (lastTime != null && Instant.now().minusMillis(IMAGE_BATCH_THRESHOLD_MS).isAfter(lastTime)) {
                        lastImageReceivedTime.remove(lineUserId);
                        log.info("⏰ หมดเวลาหน่วง โยน [รูปภาพ] เข้า Flow -> userId: {}", lineUserId);

                        // ส่ง Keyword ไปหลอกให้ Flow รู้ว่าได้รับรูปแล้ว
                        String responseText = chatFlowManager.handleTextMessage(lineUserId, "[รูปภาพ]");

                        if (responseText != null && !responseText.isEmpty()) {
                            reply(lineUserId, new ReplyMessageRequest(
                                    replyToken, toTextMessages(responseText), false
                            ));
                        }
                    }
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                    log.error("Error during image wait", e);
                }
            });
        }
        // ==========================================
        // 4. 🛡️ กรณีลูกค้าส่ง "สติกเกอร์"
        // ==========================================
        else if (event.message() instanceof StickerMessageContent) {
            log.info("🛡️ ลูกค้าส่งสติกเกอร์ -> แจ้งเตือนให้พิมพ์ข้อความ");
            reply(lineUserId, new ReplyMessageRequest(
                    replyToken,
                    List.of(new TextMessage(botProfile.botName() + "ยังไม่เข้าใจความหมายของสติกเกอร์ครับ 😅 รบกวนลูกค้าพิมพ์เป็นข้อความแจ้งน้องอีกครั้งนะครับ 🙏")),
                    false
            ));
        }
        // ==========================================
        // 5. 🛡️ กรณีลูกค้าส่ง "เสียง (Voice Message)" หรือ "วิดีโอ"
        // ==========================================
        else if (event.message() instanceof AudioMessageContent || event.message() instanceof VideoMessageContent) {
            log.info("🛡️ ลูกค้าส่งเสียงหรือวิดีโอ -> แจ้งเตือนให้พิมพ์ข้อความ/รูป");
            reply(lineUserId, new ReplyMessageRequest(
                    replyToken,
                    List.of(new TextMessage("ขออภัยด้วยครับ 😅 " + botProfile.botName() + "ยังไม่สามารถฟังเสียงหรือดูวิดีโอได้ รบกวนลูกค้าพิมพ์ข้อความ หรือส่งเป็นรูปภาพนิ่งน้า 🙏")),
                    false
            ));
        }
        // ==========================================
        // 6. 🛡️ กรณีลูกค้าส่ง "Location (แผนที่)"
        // ==========================================
        else if (event.message() instanceof LocationMessageContent locationMessage) {
            log.info("🛡️ ลูกค้าส่ง Location");

            // ⚡ โยนเข้า worker pool เช่นเดียวกับข้อความ (ภายในเรียก flow + AI)
            messageProcessingExecutor.submit(() ->
                    handleLocationMessage(lineUserId, locationMessage, replyToken));
        }
    }

    // ==========================================
    // ⚙️ ประมวลผลข้อความลูกค้า — รันบน messageProcessingExecutor (ไม่ใช่ thread ของ webhook)
    // ==========================================
    private void handleCustomerTextMessage(String lineUserId, String userMessage, String replyToken) {
        conversationLockService.runLocked(lineUserId,
                () -> handleCustomerTextMessageLocked(lineUserId, userMessage, replyToken));
    }

    private void handleCustomerTextMessageLocked(String lineUserId, String userMessage, String replyToken) {
        String msg = userMessage.toLowerCase();

        // 🚨 Panic Mode: ตรวจจับคำว่า แอดมิน / คุยกับคน
        // เช็คด้วย regex ก่อน เพื่อไม่ต้องโหลด user_states โดยไม่จำเป็นในทางปกติ
        // (ทางปกติจะโหลด state ครั้งเดียวภายใน ChatFlowManager → ตัด SELECT ซ้ำ)
        //
        // ⚠️ ยกเว้นข้อความจากปุ่มริชเมนู (เช่น "คุยกับแอดมิน") — ปุ่มนั้นทางร้านต้องการให้พาเข้า
        //    flow ปกติ (ตอบด้วยการ์ดต้อนรับให้เลือกบริการ) ไม่ใช่เรียกแอดมินทันที
        //    ถ้าไม่ยกเว้น จะโดน regex คำว่า "แอดมิน" ดักไปก่อนตั้งแต่ตรงนี้
        boolean isPanic = !botProfile.isWelcomeMenuTrigger(userMessage)
                && msg.matches(".*(แอดมิน|ติดต่อแอดมิน|คุยกับคน|อ่านดีๆ|บอท|บอกไปแล้ว|ไม่รู้เรื่อง|อะไรเนี่ย).*");

        if (isPanic) {
            // โหลด/สร้าง State เฉพาะตอน panic เท่านั้น
            UserState userState = userStateService.loadOrCreate(lineUserId);
            // เก็บบริการ/สเต็ปที่ลูกค้าคุยค้างไว้ก่อน เพราะเดี๋ยว state จะถูกทับเป็น ADMIN_MODE
            String pendingService = userState.getServiceName();
            String pendingStep = userState.getCurrentState();

            rememberStepStateForResume(userState); // จำสเต็ปเดิมไว้ให้ปุ่ม "คืนบอท" พากลับมาต่อได้
            userState.setCurrentState("ADMIN_MODE");
            userState.setLastUserMessage(userMessage); // บันทึกความจำ
            userStateRepository.save(userState);

            String customerName = getCustomerName(lineUserId);

            // แจ้งเตือนแอดมินในกลุ่มเดียวกับเคสของ flow และบอกด้วยว่าลูกค้าค้างอยู่บริการไหน สเต็ปไหน
            // แอดมินจะได้รู้บริบททันทีว่าต้องคุยต่อเรื่องผ่อนบอลลูน หรือจำนำ iCloud
            lineMessageService.sendEmergencyCard(
                    botProfile.panicGroupId(),   // ลูกค้าขอคุยกับคนโดยตรง — แยกจากกลุ่มของ flow ได้ (ADMIN_PANIC_GROUP_ID)
                    pendingService != null && !pendingService.isBlank() ? pendingService : "ติดต่อทั่วไป",
                    toServiceCode(pendingService),
                    customerName,
                    lineUserId,
                    "ลูกค้าต้องการคุยกับแอดมินนุด🫶🏻🥳💵"
                            + (pendingStep != null ? "\nค้างอยู่ที่: " + pendingStep : "")
                            + "\nข้อความ: " + userMessage
            );

            // ตอบกลับลูกค้า
            reply(lineUserId, new ReplyMessageRequest(
                    replyToken, List.of(new TextMessage("รับทราบครับ 🙏 แอดมินรับเรื่องแล้ว รบกวนรอสักครู่นะครับ ⏳")), false
            ));
            return; // 🛑 จบการทำงาน ไม่ส่งเข้า Flow
        }

        // 🧠 ส่งเข้า FlowManager เพื่อเลือก Flow บริการ
        try {
            String replyText = chatFlowManager.handleTextMessage(lineUserId, userMessage);
            if (replyText != null && !replyText.trim().isEmpty()) {
                reply(lineUserId, new ReplyMessageRequest(
                        replyToken, toTextMessages(replyText), false
                ));
            }
        } catch (Exception e) {
            log.error("❌ เกิดข้อผิดพลาดในการประมวลผลข้อความ: ", e);
            reply(lineUserId, new ReplyMessageRequest(
                    replyToken, List.of(new TextMessage("ขออภัยครับ ระบบประมวลผลขัดข้องชั่วคราว รบกวนรอแอดมินสักครู่นะครับ 🛠️")), false
            ));
        }
    }

    // ==========================================
    // ⚙️ ประมวลผลพิกัด (Location) — รันบน messageProcessingExecutor เช่นกัน
    // ==========================================
    private void handleLocationMessage(String lineUserId, LocationMessageContent locationMessage, String replyToken) {
        // แอบดึงชื่อจังหวัดหรือที่อยู่จาก Location ออกมาให้ AI ประมวลผลต่อได้เลย! (ถือว่าลูกค้าพิมพ์ข้อความ)
        String addressInfo = locationMessage.address() != null ? locationMessage.address() : "";
        String titleInfo = locationMessage.title() != null ? locationMessage.title() : "";
        String combinedLocationText = titleInfo + " " + addressInfo;

        // โยนข้อมูลที่อยู่ เข้าไปใน Flow เหมือนลูกค้าพิมพ์ตัวอักษรปกติ
        String replyText = chatFlowManager.handleTextMessage(lineUserId, combinedLocationText);
        if (replyText != null && !replyText.isEmpty()) {
            reply(lineUserId, new ReplyMessageRequest(
                    replyToken, toTextMessages(replyText), false
            ));
        } else {
            reply(lineUserId, new ReplyMessageRequest(
                    replyToken, List.of(new TextMessage(botProfile.botName() + "ได้รับพิกัดแล้วครับ 📍 รบกวนลูกค้าพิมพ์ยืนยัน 'ชื่อจังหวัด' ให้" + botProfile.botName() + "อีกครั้งเพื่อความชัวร์นะครับ 😊")), false
            ));
        }
    }

    // ==========================================
    // 🎯 รับ Event แอดมินกดปุ่ม (Postback)
    // ==========================================
    @EventMapping
    public void handlePostbackEvent(PostbackEvent event) {
        if (!webhookIdempotencyService.markAsProcessed(event.webhookEventId())) {
            return;
        }
        String postbackData = event.postback().data();
        log.info("🎯 แอดมินกดปุ่ม Postback Data: {}", postbackData);

        try {
            Map<String, String> dataMap = parsePostbackData(postbackData);
            String action = dataMap.get("action");
            String targetUserId = dataMap.get("userId");
            String cardService = dataMap.get("service"); // balloon / icloud / general — มาจากการ์ดที่แอดมินกด

            if (targetUserId == null || action == null) return;

            String customerName = getCustomerName(targetUserId);
            PostbackResult result = conversationLockService.callLocked(targetUserId,
                    () -> processPostbackAction(action, cardService, targetUserId, customerName));

            String adminReply = notifyCustomerThenBuildAdminReply(targetUserId, result);

            // ตอบแอดมินในกลุ่ม
            if (adminReply != null && !adminReply.isBlank()) {
                reply(new ReplyMessageRequest(event.replyToken(), List.of(new TextMessage(adminReply)), false));
            }

        } catch (Exception e) {
            log.error("❌ Error processing postback: ", e);
        }
    }

    /**
     * เด้งแจ้งลูกค้า "ก่อน" แล้วค่อยสร้างข้อความตอบแอดมิน — จะได้บอกแอดมินได้ว่าส่งถึงลูกค้าจริงหรือไม่
     * push หาลูกค้ากินโควตาข้อความ LINE OA ถ้าโควตาหมด LINE จะไม่รับ แต่ reply ตอบแอดมินยังส่งได้เสมอ
     * → แนบข้อความที่ส่งไม่ถึงไว้ให้แอดมินคัดลอกไปส่งเอง (เช่นตารางราคาผ่อนหลังอนุมัติ)
     */
    String notifyCustomerThenBuildAdminReply(String targetUserId, PostbackResult result) {
        String adminReply = result.adminReplyMessage();
        if (result.messageToCustomer() == null) return adminReply;

        List<String> customerBubbles = ChatReply.split(result.messageToCustomer());
        if (lineMessageService.trySendTextMessages(targetUserId, customerBubbles)) return adminReply;
        return adminReply + CUSTOMER_PUSH_FAILED_NOTICE + String.join("\n\n", customerBubbles);
    }

    PostbackResult processPostbackAction(String action, String targetUserId, String customerName) {
        return processPostbackAction(action, null, targetUserId, customerName);
    }

    PostbackResult processPostbackAction(String action, String cardService, String targetUserId, String customerName) {
        PostbackResult result = decidePostbackAction(action, cardService, targetUserId, customerName);
        // 💛 ปุ่มแอดมินที่ส่งข้อความหาลูกค้า (อนุมัติ / คืนบอท) = รอลูกค้าตอบต่อ → เริ่มนับ 20 นาทีของข้อความแอดมินโชคใหม่
        // (ปุ่มที่พักบอทไว้ เช่นอนุมัติจำนำ iCloud ตัวตั้งเวลาจะข้ามเองเพราะ state อยู่ในมือแอดมิน)
        if (result.messageToCustomer() != null) {
            userStateRepository.touchLastInteraction(targetUserId, LocalDateTime.now(BANGKOK_ZONE));
        }
        return result;
    }

    private PostbackResult decidePostbackAction(String action, String cardService, String targetUserId, String customerName) {
        UserState state = userStateService.loadOrCreate(targetUserId);

        boolean isApprove = APPROVE_ACTIONS.contains(action);
        boolean isReject = REJECT_ACTIONS.contains(action);
        if (isApprove || isReject) {
            // 🛡️ การ์ดเป็นของบริการหนึ่ง แต่ลูกค้าเปลี่ยนไปอีกบริการแล้ว → ห้ามทำอะไร
            // (เช่นกดการ์ดบอลลูนกับลูกค้าที่ตอนนี้อยู่จำนำ iCloud จะพาไปขั้นราคาบอลลูนผิดๆ)
            String customerService = toServiceCode(state.getServiceName());
            if (isFlowService(cardService) && isFlowService(customerService) && !cardService.equals(customerService)) {
                return new PostbackResult("⚠️ การ์ดนี้เป็นเคส " + serviceLabel(cardService)
                        + " แต่ตอนนี้ลูกค้า (" + customerName + ") อยู่บริการ " + serviceLabel(customerService)
                        + " แล้ว — ระบบไม่ได้ทำอะไรครับ", null);
            }
            if (ICLOUD_CODE.equals(cardService)) {
                return isApprove
                        ? approveIcloudPhoto(state, customerName)
                        : rejectIcloudPhoto(state, customerName);
            }
        }

        return switch (action) {
            case "approve", "approve_doc", "approve_credit" ->
                    approveCase(state, targetUserId, customerName);
            case "reject", "reject_credit" -> rejectCase(state, customerName);
            case "take_case" -> takeCase(state, customerName);
            case "resume_bot" -> resumeBot(state, customerName);
            default -> new PostbackResult("", null);
        };
    }

    private PostbackResult approveCase(UserState state, String targetUserId, String customerName) {
        if ("ADMIN_PHOTO_CHECK".equals(state.getCurrentState())) {
            state.setCurrentState("STEP_9_APPROVED_PHOTO");
            userStateRepository.save(state);
            String customerMessage = chatFlowManager.handleTextMessage(targetUserId, "continue");
            return new PostbackResult(
                    "✅ ตรวจสภาพผ่าน! (ลูกค้า: " + customerName + ")\nบอทกำลังขอรูปตั้งค่าต่อครับ",
                    customerMessage);
        }

        state.setCurrentState("STEP_5_PRICING");
        userStateRepository.save(state);
        String pricingMessage = chatFlowManager.handleTextMessage(targetUserId, "continue");
        String customerMessage = "🎉 ยินดีด้วยครับ! ข้อมูลของคุณได้รับการอนุมัติเรียบร้อยแล้ว แอดมินจะรีบดำเนินการขั้นตอนต่อไปให้นะครับ";
        if (pricingMessage != null) {
            customerMessage += "\n\n" + pricingMessage;
        }
        return new PostbackResult(
                "✅ อนุมัติเคสผ่านเรียบร้อย! (ลูกค้า: " + customerName + ")\nระบบส่งราคาให้ลูกค้าแล้วครับ",
                customerMessage);
    }

    // ==========================================
    // 🔒 จำนำ iCloud — ปุ่มบนการ์ดตรวจรูปรอบเครื่อง
    // ทำงานเฉพาะตอนลูกค้ารอตรวจรูปอยู่จริงเท่านั้น (กดซ้ำ / การ์ดเก่า / ลูกค้าเริ่มใหม่ไปแล้ว → ไม่ทำอะไร)
    // ==========================================
    private PostbackResult approveIcloudPhoto(UserState state, String customerName) {
        if (!isWaitingForIcloudPhotoCheck(state)) return icloudCardNoLongerPending(state, customerName);

        state.setCurrentState("ADMIN_MODE"); // แอดมินคุยรายละเอียดการจำนำต่อในแชทเอง — บอทเงียบ
        state.setPreviousState(null);
        userStateRepository.save(state);
        return new PostbackResult(
                "✅ รูปรอบเครื่องผ่าน — 🔒 จำนำ iCloud (ลูกค้า: " + customerName + ")\n"
                        + "บอทแจ้งลูกค้าแล้ว แอดมินคุยรายละเอียดการจำนำต่อในแชทได้เลยครับ",
                "แอดมินตรวจสอบรูปรอบเครื่องผ่านเรียบร้อยครับ ✨ เดี๋ยวแอดมินแจ้งรายละเอียดการจำนำให้ต่อนะครับ 🙏🏻");
    }

    private PostbackResult rejectIcloudPhoto(UserState state, String customerName) {
        if (!isWaitingForIcloudPhotoCheck(state)) return icloudCardNoLongerPending(state, customerName);

        state.setCurrentState("REJECTED");
        userStateRepository.save(state);
        return new PostbackResult(
                "❌ รูปรอบเครื่องไม่ผ่าน — 🔒 จำนำ iCloud (ลูกค้า: " + customerName + ")\n(บอทแจ้งลูกค้าแล้ว)",
                PHOTO_REJECTED_CUSTOMER_MESSAGE);
    }

    private boolean isWaitingForIcloudPhotoCheck(UserState state) {
        return "ADMIN_PHOTO_CHECK".equals(state.getCurrentState())
                && ICLOUD_CODE.equals(toServiceCode(state.getServiceName()));
    }

    private PostbackResult icloudCardNoLongerPending(UserState state, String customerName) {
        return new PostbackResult(
                "⚠️ เคส 🔒 จำนำ iCloud ของลูกค้า (" + customerName + ") ไม่ได้รอตรวจรูปแล้ว"
                        + " (อาจกดปุ่มไปแล้ว หรือลูกค้าเริ่มใหม่) — ระบบไม่ได้ทำอะไรเพิ่มครับ",
                null);
    }

    private PostbackResult rejectCase(UserState state, String customerName) {
        boolean isPhotoCheck = "ADMIN_PHOTO_CHECK".equals(state.getCurrentState());
        String adminMessage = isPhotoCheck
                ? "❌ ปฏิเสธสภาพเครื่องเรียบร้อยครับ (ลูกค้า: " + customerName + ")\n(บอทแจ้งลูกค้าแล้ว)"
                : "❌ เคสนี้ถูกปฏิเสธเรียบร้อยครับ (ลูกค้า: " + customerName + ")";
        String customerMessage = isPhotoCheck
                ? PHOTO_REJECTED_CUSTOMER_MESSAGE
                : "ต้องขออภัยด้วยนะครับ 🙏 จากการตรวจสอบข้อมูล ยังไม่ผ่านเกณฑ์การพิจารณาครับ หากมีข้อสงสัยสอบถามแอดมินได้เลยครับ";
        state.setCurrentState("REJECTED");
        userStateRepository.save(state);
        return new PostbackResult(adminMessage, customerMessage);
    }

    private PostbackResult takeCase(UserState state, String customerName) {
        rememberStepStateForResume(state);
        state.setCurrentState("ADMIN_MODE");
        userStateRepository.save(state);
        return new PostbackResult(
                "💬 รับเรื่องแล้ว! (ปิดบอทชั่วคราว) คุยกับลูกค้า (" + customerName + ") ต่อในแชท 1-on-1 ได้เลยครับ",
                "แอดมินมารับเรื่องแล้วครับ! พิมพ์สอบถามได้เลยครับ 👇");
    }

    private PostbackResult resumeBot(UserState state, String customerName) {
        String previousState = state.getPreviousState();
        state.setCurrentState(previousState != null ? previousState : "STEP_1_INFO");
        state.setPreviousState(null);
        if (state.getServiceName() == null || state.getServiceName().isBlank()) {
            state.setServiceName(BALLOON_SERVICE);
        }
        userStateRepository.save(state);
        return new PostbackResult(
                "▶️ เปิดบอทให้ดูแลลูกค้า (" + customerName + ") ต่อแล้วครับ",
                botProfile.botName() + "กลับมาดูแลต่อแล้วครับ ✨ รบกวนลูกค้าพิมพ์คำตอบของขั้นตอนเมื่อสักครู่นี้ ให้" + botProfile.botName() + "บันทึกลงระบบอีกครั้งนะครับ 👇");
    }

    record PostbackResult(String adminReplyMessage, String messageToCustomer) {
    }

    private Map<String, String> parsePostbackData(String data) {
        Map<String, String> map = new HashMap<>();
        if (data == null || data.isEmpty()) return map;
        for (String pair : data.split("&")) {
            String[] kv = pair.split("=");
            if (kv.length == 2) map.put(kv[0], kv[1]);
        }
        return map;
    }

    /**
     * ตอบกลับผ่าน reply token แล้ว log ถ้า LINE ไม่รับ (เช่น reply token หมดอายุ) — เดิมไม่มีการตรวจผลเลย
     * ไม่ block thread: reply ไม่กินโควตา และไม่มีอะไรต้องทำต่อถ้าส่งไม่ผ่าน นอกจากบันทึกไว้ใน log
     */
    private void reply(ReplyMessageRequest request) {
        reply(null, request);
    }

    /**
     * ตอบ "ลูกค้า" ผ่าน reply token — LINE รับแล้วส่งสำเนาให้ระบบแชทของร้าน ({@link com.example.linechatbotddmobile.service.line.ChatMirror})
     * customerUserId = null (ตอบในกลุ่มแอดมิน) = ไม่ส่งสำเนา · สำเนามีปัญหาไม่กระทบการตอบ
     */
    private void reply(String customerUserId, ReplyMessageRequest request) {
        messagingApiClient.replyMessage(request).whenComplete((ignored, error) -> {
            if (error != null) {
                log.error("❌ LINE ไม่รับ reply → {}", LineApiErrors.describe(error));
                return;
            }
            if (customerUserId == null) return;
            try {
                chatMirror.replied(customerUserId, request.replyToken(), request.messages());
            } catch (RuntimeException e) {
                log.warn("🪞 ส่งสำเนา reply ให้ระบบแชทไม่ได้: {}", e.toString());
            }
        });
    }

    /**
     * แปลงข้อความตอบลูกค้าเป็น message ของ LINE — flow ที่ต้องการหลายบับเบิลจะคั่นด้วย ChatReply
     * (ข้อความปกติที่ไม่มีตัวคั่น ได้ 1 บับเบิลเหมือนเดิม)
     */
    static List<Message> toTextMessages(String text) {
        return ChatReply.split(text).stream()
                .map(bubble -> (Message) new TextMessage(bubble))
                .toList();
    }

        private String getCustomerName(String userId) {
        return lineProfileService.getDisplayName(userId);
    }

    /**
     * แปลงชื่อบริการภาษาไทย → โค้ดสั้นที่การ์ดแอดมินใช้ (ไปอยู่ใน postback data)
     */
    private String toServiceCode(String serviceName) {
        if (serviceName == null || serviceName.isBlank()) return "general";
        if (serviceName.contains("บอลลูน")) return BALLOON_CODE;
        if (serviceName.contains("iCloud") || serviceName.contains("จำนำ")) return ICLOUD_CODE;
        return "general";
    }

    private boolean isFlowService(String serviceCode) {
        return BALLOON_CODE.equals(serviceCode) || ICLOUD_CODE.equals(serviceCode);
    }

    private String serviceLabel(String serviceCode) {
        return ICLOUD_CODE.equals(serviceCode) ? "🔒 จำนำ iCloud" : "🎈 ผ่อนบอลลูน";
    }

    /**
     * จำสเต็ปปัจจุบันไว้ให้ปุ่ม "คืนบอท" (resume_bot) พาลูกค้ากลับมาต่อได้ถูกที่
     * เก็บเฉพาะ state ที่เป็นสเต็ปของ flow จริงๆ — ถ้าเผลอเก็บ ADMIN_MODE/REJECTED ทับ
     * ตอนกดคืนบอทจะวนกลับเข้าโหมดแอดมินอีกรอบ = บอทเงียบถาวร
     */
    private void rememberStepStateForResume(UserState userState) {
        String currentState = userState.getCurrentState();
        if (currentState != null && currentState.startsWith("STEP_")) {
            userState.setPreviousState(currentState);
        }
    }
}
