package com.example.linechatbotddmobile.controller;

import com.example.linechatbotddmobile.entity.UserState;
import com.example.linechatbotddmobile.repository.UserStateRepository;
import com.example.linechatbotddmobile.service.line.ChatFlowManager;
import com.example.linechatbotddmobile.service.line.LineMessageService;
import com.example.linechatbotddmobile.service.line.LineProfileService;
import com.example.linechatbotddmobile.service.line.UserConversationLockService;
import com.example.linechatbotddmobile.service.line.UserStateService;
import com.example.linechatbotddmobile.service.line.WebhookIdempotencyService;
import com.linecorp.bot.messaging.client.MessagingApiClient;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.Mockito;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class LineWebhookControllerPostbackTests {

    private static final String USER_ID = "U-postback-test";

    private UserStateRepository repository;
    private UserStateService userStateService;
    private ChatFlowManager chatFlowManager;
    private LineMessageService lineMessageService;
    private LineWebhookController controller;

    @BeforeEach
    void setUp() {
        repository = Mockito.mock(UserStateRepository.class);
        userStateService = Mockito.mock(UserStateService.class);
        chatFlowManager = Mockito.mock(ChatFlowManager.class);
        lineMessageService = Mockito.mock(LineMessageService.class);
        controller = new LineWebhookController(
                chatFlowManager,
                Mockito.mock(MessagingApiClient.class),
                repository,
                lineMessageService,
                Mockito.mock(LineProfileService.class),
                Mockito.mock(WebhookIdempotencyService.class),
                userStateService,
                new UserConversationLockService(),
                com.example.linechatbotddmobile.config.BotProfile.legacy());
    }

    @AfterEach
    void tearDown() {
        controller.shutdownExecutors();
    }

    @Test
    void takeCasePausesBotAndRemembersTheCurrentStep() {
        UserState state = state("STEP_6_FACEID", null, "ผ่อนบอลลูน");
        when(userStateService.loadOrCreate(USER_ID)).thenReturn(state);

        LineWebhookController.PostbackResult result =
                controller.processPostbackAction("take_case", USER_ID, "ลูกค้าทดสอบ");

        assertThat(state.getCurrentState()).isEqualTo("ADMIN_MODE");
        assertThat(state.getPreviousState()).isEqualTo("STEP_6_FACEID");
        assertThat(result.messageToCustomer()).contains("แอดมินมารับเรื่องแล้ว");
        verify(repository).save(state);
    }

    @Test
    void resumeBotReturnsToRememberedStepWithoutChangingTheService() {
        UserState state = state("ADMIN_MODE", "STEP_6_FACEID", "ผ่อนบอลลูน");
        when(userStateService.loadOrCreate(USER_ID)).thenReturn(state);

        LineWebhookController.PostbackResult result =
                controller.processPostbackAction("resume_bot", USER_ID, "ลูกค้าทดสอบ");

        assertThat(state.getCurrentState()).isEqualTo("STEP_6_FACEID");
        assertThat(state.getPreviousState()).isNull();
        assertThat(state.getServiceName()).isEqualTo("ผ่อนบอลลูน");
        assertThat(result.messageToCustomer()).contains("กลับมาดูแลต่อแล้ว");
        verify(repository).save(state);
    }

    @Test
    void resumeBotRepairsMissingServiceAndUsesSafeStartWithoutPreviousStep() {
        UserState state = state("ADMIN_MODE", null, null);
        when(userStateService.loadOrCreate(USER_ID)).thenReturn(state);

        controller.processPostbackAction("resume_bot", USER_ID, "ลูกค้าทดสอบ");

        assertThat(state.getCurrentState()).isEqualTo("STEP_1_INFO");
        assertThat(state.getServiceName()).isEqualTo("ผ่อนบอลลูน");
    }

    // ══════════════════════════════════════════════════════════
    // 🔒 จำนำ iCloud — ปุ่มบนการ์ดตรวจรูปรอบเครื่อง
    // ══════════════════════════════════════════════════════════

    @Test
    void icloudPhotoApprovalTellsTheCustomerAndHandsTheChatToTheAdmin() {
        UserState state = state("ADMIN_PHOTO_CHECK", "STEP_9_ICLOUD_PHOTOS", "จำนำ iCloud");
        when(userStateService.loadOrCreate(USER_ID)).thenReturn(state);

        LineWebhookController.PostbackResult result =
                controller.processPostbackAction("approve", "icloud", USER_ID, "ลูกค้าทดสอบ");

        assertThat(state.getCurrentState()).isEqualTo("ADMIN_MODE");
        assertThat(state.getPreviousState()).isNull();
        assertThat(state.getServiceName()).isEqualTo("จำนำ iCloud");
        assertThat(result.adminReplyMessage()).contains("รูปรอบเครื่องผ่าน").contains("🔒 จำนำ iCloud").contains("ลูกค้าทดสอบ");
        assertThat(result.messageToCustomer()).contains("ตรวจสอบรูปรอบเครื่องผ่าน").contains("รายละเอียดการจำนำ");
        // ต้องไม่วิ่งเข้าขั้นของผ่อนบอลลูน (ขอรูปตั้งค่า / เสนอราคา)
        verify(chatFlowManager, never()).handleTextMessage(anyString(), anyString());
        verify(repository).save(state);
    }

    @Test
    void icloudPhotoRejectionSendsThePhotoRejectionMessage() {
        UserState state = state("ADMIN_PHOTO_CHECK", "STEP_9_ICLOUD_PHOTOS", "จำนำ iCloud");
        when(userStateService.loadOrCreate(USER_ID)).thenReturn(state);

        LineWebhookController.PostbackResult result =
                controller.processPostbackAction("reject", "icloud", USER_ID, "ลูกค้าทดสอบ");

        assertThat(state.getCurrentState()).isEqualTo("REJECTED");
        assertThat(result.adminReplyMessage()).contains("ไม่ผ่าน").contains("🔒 จำนำ iCloud");
        assertThat(result.messageToCustomer()).contains("สภาพเครื่องยังไม่ตรงตามเงื่อนไข");
        verify(chatFlowManager, never()).handleTextMessage(anyString(), anyString());
    }

    @Test
    void pressingAnIcloudCardAgainDoesNothing() {
        // กดซ้ำหลังอนุมัติไปแล้ว (state = ADMIN_MODE) → ห้ามไหลไปขั้นเสนอราคาของบอลลูน
        UserState state = state("ADMIN_MODE", null, "จำนำ iCloud");
        when(userStateService.loadOrCreate(USER_ID)).thenReturn(state);

        LineWebhookController.PostbackResult approve =
                controller.processPostbackAction("approve", "icloud", USER_ID, "ลูกค้าทดสอบ");
        LineWebhookController.PostbackResult reject =
                controller.processPostbackAction("reject", "icloud", USER_ID, "ลูกค้าทดสอบ");

        assertThat(state.getCurrentState()).isEqualTo("ADMIN_MODE");
        assertThat(approve.adminReplyMessage()).contains("ไม่ได้รอตรวจรูปแล้ว");
        assertThat(approve.messageToCustomer()).isNull();
        assertThat(reject.messageToCustomer()).isNull();
        verify(repository, never()).save(any(UserState.class));
        verify(chatFlowManager, never()).handleTextMessage(anyString(), anyString());
    }

    @Test
    void icloudCardDoesNothingAfterTheCustomerRestartedFromScratch() {
        // ลูกค้าพิมพ์ "เริ่มใหม่" → state ถูกลบ แล้วสร้างใหม่ว่างๆ
        UserState state = state(null, null, null);
        when(userStateService.loadOrCreate(USER_ID)).thenReturn(state);

        LineWebhookController.PostbackResult result =
                controller.processPostbackAction("approve", "icloud", USER_ID, "ลูกค้าทดสอบ");

        assertThat(result.messageToCustomer()).isNull();
        assertThat(state.getCurrentState()).isNull();
    }

    @Test
    void balloonCardOnACustomerNowInIcloudIsRefused() {
        UserState state = state("ADMIN_PHOTO_CHECK", "STEP_9_ICLOUD_PHOTOS", "จำนำ iCloud");
        when(userStateService.loadOrCreate(USER_ID)).thenReturn(state);

        LineWebhookController.PostbackResult result =
                controller.processPostbackAction("approve", "balloon", USER_ID, "ลูกค้าทดสอบ");

        assertThat(state.getCurrentState()).isEqualTo("ADMIN_PHOTO_CHECK");
        assertThat(result.adminReplyMessage()).contains("🎈 ผ่อนบอลลูน").contains("🔒 จำนำ iCloud");
        assertThat(result.messageToCustomer()).isNull();
        verify(chatFlowManager, never()).handleTextMessage(anyString(), anyString());
    }

    @Test
    void icloudCardOnACustomerNowInBalloonIsRefused() {
        UserState state = state("ADMIN_PHOTO_CHECK", "STEP_9_SETTINGS_PHOTO", "ผ่อนบอลลูน");
        when(userStateService.loadOrCreate(USER_ID)).thenReturn(state);

        LineWebhookController.PostbackResult result =
                controller.processPostbackAction("reject", "icloud", USER_ID, "ลูกค้าทดสอบ");

        assertThat(state.getCurrentState()).isEqualTo("ADMIN_PHOTO_CHECK");
        assertThat(result.messageToCustomer()).isNull();
    }

    @Test
    void balloonPhotoApprovalStillContinuesTheBalloonFlow() {
        UserState state = state("ADMIN_PHOTO_CHECK", null, "ผ่อนบอลลูน");
        when(userStateService.loadOrCreate(USER_ID)).thenReturn(state);
        when(chatFlowManager.handleTextMessage(USER_ID, "continue")).thenReturn("ขอรูปตั้งค่า");

        LineWebhookController.PostbackResult result =
                controller.processPostbackAction("approve", "balloon", USER_ID, "ลูกค้าทดสอบ");

        assertThat(state.getCurrentState()).isEqualTo("STEP_9_APPROVED_PHOTO");
        assertThat(result.messageToCustomer()).isEqualTo("ขอรูปตั้งค่า");
    }

    // ══════════════════════════════════════════════════════════
    // 💛 ข้อความแอดมินโชค — ปุ่มที่ส่งข้อความหาลูกค้าเริ่มนับ 20 นาทีใหม่
    // ══════════════════════════════════════════════════════════

    @Test
    void buttonThatMessagesTheCustomerRestartsTheIdleClock() {
        UserState state = state("ADMIN_MODE", "STEP_6_FACEID", "ผ่อนบอลลูน");
        when(userStateService.loadOrCreate(USER_ID)).thenReturn(state);

        controller.processPostbackAction("resume_bot", USER_ID, "ลูกค้าทดสอบ");

        verify(repository).touchLastInteraction(org.mockito.ArgumentMatchers.eq(USER_ID), any());
    }

    @Test
    void buttonThatDoesNotMessageTheCustomerLeavesTheClockAlone() {
        UserState state = state("ADMIN_MODE", null, "จำนำ iCloud");
        when(userStateService.loadOrCreate(USER_ID)).thenReturn(state);

        controller.processPostbackAction("approve", "icloud", USER_ID, "ลูกค้าทดสอบ"); // การ์ดเก่า → ไม่ทำอะไร

        verify(repository, never()).touchLastInteraction(anyString(), any());
    }

    // ══════════════════════════════════════════════════════════
    // 📮 ส่งข้อความหาลูกค้าหลังแอดมินกดปุ่ม — push ไม่ผ่าน (เช่นโควตาหมด) ต้องบอกแอดมิน
    // ══════════════════════════════════════════════════════════

    @Test
    void deliveredCustomerMessageLeavesTheAdminReplyAsIs() {
        when(lineMessageService.trySendTextMessages(Mockito.eq(USER_ID), any())).thenReturn(true);

        String adminReply = controller.notifyCustomerThenBuildAdminReply(USER_ID,
                new LineWebhookController.PostbackResult("✅ อนุมัติแล้ว", "ราคา 6 เดือน งวดละ 1,190 บ."));

        assertThat(adminReply).isEqualTo("✅ อนุมัติแล้ว");
        verify(lineMessageService).trySendTextMessages(USER_ID, java.util.List.of("ราคา 6 เดือน งวดละ 1,190 บ."));
    }

    @Test
    void failedCustomerPushTellsTheAdminAndHandsThemTheMessageToSend() {
        when(lineMessageService.trySendTextMessages(Mockito.eq(USER_ID), any())).thenReturn(false);

        String adminReply = controller.notifyCustomerThenBuildAdminReply(USER_ID,
                new LineWebhookController.PostbackResult("✅ อนุมัติแล้ว",
                        com.example.linechatbotddmobile.util.ChatReply.bubbles("ยินดีด้วยครับ", "ราคา 6 เดือน งวดละ 1,190 บ.")));

        assertThat(adminReply)
                .startsWith("✅ อนุมัติแล้ว")
                .contains("ส่งข้อความหาลูกค้าไม่สำเร็จ")
                .contains("โควตาข้อความ push")
                .endsWith("ยินดีด้วยครับ\n\nราคา 6 เดือน งวดละ 1,190 บ.")
                .doesNotContain("BUBBLE_BREAK");
    }

    @Test
    void nothingToSendMeansNoPush() {
        String adminReply = controller.notifyCustomerThenBuildAdminReply(USER_ID,
                new LineWebhookController.PostbackResult("⚠️ ไม่ได้ทำอะไร", null));

        assertThat(adminReply).isEqualTo("⚠️ ไม่ได้ทำอะไร");
        verify(lineMessageService, never()).trySendTextMessages(anyString(), any());
    }

    private static UserState state(String currentState, String previousState, String serviceName) {
        UserState state = new UserState();
        state.setLineUserId(USER_ID);
        state.setCurrentState(currentState);
        state.setPreviousState(previousState);
        state.setServiceName(serviceName);
        return state;
    }

    // ══════════════════════════════════════════════════════════
    // เลขกลุ่มสำหรับ .env (ตอนบอทเข้ากลุ่ม + คำสั่ง /groupid)
    // ══════════════════════════════════════════════════════════

    @Test
    void groupIdMessageTellsWhichEnvVariableToSet() {
        String msg = controller.groupIdMessage("Cabc123");
        assertThat(msg).contains("Cabc123")
                .contains("ADMIN_MAIN_GROUP_ID=Cabc123")
                .contains("ADMIN_PANIC_GROUP_ID=Cabc123")
                .doesNotContain("✅");
        // กลุ่มที่ตั้งไว้แล้ว → บอกว่าใช้อยู่
        assertThat(controller.groupIdMessage(com.example.linechatbotddmobile.config.AdminGroup.MAIN_GROUP_ID))
                .contains("✅ กลุ่มนี้คือกลุ่มแอดมินหลักของบอทอยู่แล้ว");
    }

    @Test
    void joiningAGroupRepliesWithTheGroupId() {
        MessagingApiClient client = Mockito.mock(MessagingApiClient.class);
        WebhookIdempotencyService idem = Mockito.mock(WebhookIdempotencyService.class);
        when(idem.markAsProcessed(any())).thenReturn(true);
        when(client.replyMessage(any())).thenReturn(new java.util.concurrent.CompletableFuture<>());
        LineWebhookController c = new LineWebhookController(chatFlowManager, client, repository, lineMessageService,
                Mockito.mock(LineProfileService.class), idem, userStateService, new UserConversationLockService(),
                com.example.linechatbotddmobile.config.BotProfile.of("exchange", "", "", ""));

        com.linecorp.bot.webhook.model.JoinEvent join = Mockito.mock(com.linecorp.bot.webhook.model.JoinEvent.class);
        when(join.webhookEventId()).thenReturn("ev-1");
        when(join.replyToken()).thenReturn("rt-1");
        when(join.source()).thenReturn(new com.linecorp.bot.webhook.model.GroupSource("Cnewgroup", "Uinviter"));

        c.handleJoinEvent(join);

        org.mockito.ArgumentCaptor<com.linecorp.bot.messaging.model.ReplyMessageRequest> r =
                org.mockito.ArgumentCaptor.forClass(com.linecorp.bot.messaging.model.ReplyMessageRequest.class);
        verify(client).replyMessage(r.capture());
        assertThat(r.getValue().replyToken()).isEqualTo("rt-1");
        String text = ((com.linecorp.bot.messaging.model.TextMessage) r.getValue().messages().get(0)).text();
        assertThat(text).contains("Cnewgroup").contains("ADMIN_MAIN_GROUP_ID=Cnewgroup");
    }
}
