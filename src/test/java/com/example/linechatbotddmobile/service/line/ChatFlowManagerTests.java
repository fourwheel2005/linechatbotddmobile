package com.example.linechatbotddmobile.service.line;

import com.example.linechatbotddmobile.config.BotProfile;
import com.example.linechatbotddmobile.entity.UserState;
import com.example.linechatbotddmobile.repository.ChatHistoryRepository;
import com.example.linechatbotddmobile.repository.UserStateRepository;
import com.example.linechatbotddmobile.service.ai.AiChatService;
import com.example.linechatbotddmobile.service.flow.ServiceFlowHandler;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.Mockito;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * เทสต์การ "เลือกทาง" ของ {@link ChatFlowManager} — จุดที่ทำให้ลูกค้าหลุดออกจาก flow
 * แล้วไปโดน AI ตอบแทน ซึ่งเป็นอาการ "บอทตอบไม่เข้า flow"
 *
 * โฟกัสที่ 3 เรื่อง:
 *   - ลูกค้าที่มี state ค้างอยู่ ต้องกลับเข้า flow ได้เมื่อแสดงความสนใจ
 *   - คำตอบกลาง flow ต้องไม่ถูกคีย์เวิร์ด (จำนำ / ผ่อน) ดึงออกจาก flow
 *   - ปุ่มริชเมนู / ปุ่มการ์ดต้อนรับ ต้องพาเข้า flow เดิมได้
 */
class ChatFlowManagerTests {

    private static final String USER_ID = "U-test-1234";
    private static final String BALLOON_REPLY = "ข้อความจาก BalloonFlowService";
    private static final String ICLOUD_REPLY = "ข้อความจาก IcloudFlowService";

    private UserStateRepository userStateRepository;
    private ChatHistoryRepository chatHistoryRepository;
    private AiChatService aiChatService;
    private LineMessageService lineMessageService;
    private UserStateService userStateService;
    private UserConversationLockService conversationLockService;
    private ServiceFlowHandler balloonHandler;
    private ServiceFlowHandler icloudHandler;
    private ChatFlowManager manager;

    @BeforeEach
    void setUp() {
        userStateRepository = Mockito.mock(UserStateRepository.class);
        chatHistoryRepository = Mockito.mock(ChatHistoryRepository.class);
        aiChatService = Mockito.mock(AiChatService.class);
        lineMessageService = Mockito.mock(LineMessageService.class);
        userStateService = Mockito.mock(UserStateService.class);
        conversationLockService = new UserConversationLockService();
        balloonHandler = Mockito.mock(ServiceFlowHandler.class);
        icloudHandler = Mockito.mock(ServiceFlowHandler.class);

        when(balloonHandler.supports("ผ่อนบอลลูน")).thenReturn(true);
        when(balloonHandler.getServiceName()).thenReturn("ผ่อนบอลลูน");
        when(balloonHandler.processMessage(any(UserState.class), anyString())).thenReturn(BALLOON_REPLY);
        when(icloudHandler.supports("จำนำ iCloud")).thenReturn(true);
        when(icloudHandler.getServiceName()).thenReturn("จำนำ iCloud");
        when(icloudHandler.processMessage(any(UserState.class), anyString())).thenReturn(ICLOUD_REPLY);
        when(aiChatService.generateResponse(anyString(), anyString())).thenReturn("คำตอบจาก AI");

        manager = newManager(BotProfile.legacy());
    }

    private ChatFlowManager newManager(BotProfile profile) {
        return new ChatFlowManager(
                userStateRepository,
                List.of(balloonHandler, icloudHandler),
                aiChatService,
                chatHistoryRepository,
                lineMessageService,
                userStateService,
                conversationLockService,
                profile
        );
    }

    private UserState givenState(String currentState, String serviceName) {
        UserState userState = new UserState();
        userState.setLineUserId(USER_ID);
        userState.setCurrentState(currentState);
        userState.setServiceName(serviceName);
        when(userStateService.loadOrCreate(USER_ID)).thenReturn(userState);
        return userState;
    }

    // ══════════════════════════════════════════════════════════
    // กลับเข้า flow ได้
    // ══════════════════════════════════════════════════════════

    @Test
    void welcomeCardButtonAlwaysRestartsBalloonFlow() {
        UserState userState = givenState("ADMIN_MODE", "จำนำ iCloud");

        String reply = manager.handleTextMessage(USER_ID, "สนใจผ่อนบอลลูน");

        assertThat(reply).isEqualTo(BALLOON_REPLY);
        assertThat(userState.getCurrentState()).isEqualTo("STEP_1_INFO");
        assertThat(userState.getServiceName()).isEqualTo("ผ่อนบอลลูน");
        verify(aiChatService, never()).generateResponse(anyString(), anyString());
    }

    @Test
    void customerTypingLooseKeywordEntersBalloonFlow() {
        // ลูกค้าพิมพ์เองว่า "สนใจบอลลูน" (ไม่ตรงข้อความปุ่ม) และมี state เก่าค้างอยู่
        UserState userState = givenState("REJECTED", "ผ่อนบอลลูน");

        String reply = manager.handleTextMessage(USER_ID, "สนใจบอลลูน");

        assertThat(reply).isEqualTo(BALLOON_REPLY);
        assertThat(userState.getCurrentState()).isEqualTo("STEP_1_INFO");
        verify(aiChatService, never()).generateResponse(anyString(), anyString());
    }

    @Test
    void customerWithIcloudServiceNameCanStillStartBalloonFlow() {
        // ลูกค้าจำนำ iCloud ที่จบเคสไปแล้ว (REJECTED) ต้องเปลี่ยนมาสนใจผ่อนบอลลูนได้
        UserState userState = givenState("REJECTED", "จำนำ iCloud");

        String reply = manager.handleTextMessage(USER_ID, "สนใจผ่อน");

        assertThat(reply).isEqualTo(BALLOON_REPLY);
        assertThat(userState.getServiceName()).isEqualTo("ผ่อนบอลลูน");
        verify(aiChatService, never()).generateResponse(anyString(), anyString());
    }

    @Test
    void orphanStepStateWithoutServiceNameIsRepairedAndDispatched() {
        // state ค้างที่ STEP_* แต่ serviceName หาย (เช่นหลังแอดมินกดคืนบอทจาก panic mode)
        UserState userState = givenState("STEP_5_REPAIR", null);

        String reply = manager.handleTextMessage(USER_ID, "25");

        assertThat(reply).isEqualTo(BALLOON_REPLY);
        assertThat(userState.getServiceName()).isEqualTo("ผ่อนบอลลูน");
        assertThat(userState.getCurrentState()).isEqualTo("STEP_5_REPAIR"); // ไม่รีเซ็ตสเต็ปที่ค้างอยู่
        verify(aiChatService, never()).generateResponse(anyString(), anyString());
    }

    @Test
    void brandNewCustomerShowingInterestEntersBalloonFlow() {
        UserState newState = new UserState();
        newState.setLineUserId(USER_ID);
        when(userStateService.loadOrCreate(USER_ID)).thenReturn(newState);

        String reply = manager.handleTextMessage(USER_ID, "สนใจผ่อนไอโฟนครับ");

        assertThat(reply).isEqualTo(BALLOON_REPLY);
        verify(aiChatService, never()).generateResponse(anyString(), anyString());
    }

    // ══════════════════════════════════════════════════════════
    // ไม่ถูกดึงออกจาก flow กลางคัน
    // ══════════════════════════════════════════════════════════

    @Test
    void midFlowAnswerAboutPawnStaysInFlow() {
        // STEP_8 ถามว่า "ติดผ่อน / ติด iCloud ร้านอื่นไหม" → คำตอบต้องวิ่งเข้า flow ไม่ใช่เข้าโหมดจำนำ
        UserState userState = givenState("STEP_8_DEVICE_PHOTOS", "ผ่อนบอลลูน");

        String reply = manager.handleTextMessage(USER_ID, "ไม่ได้จำนำที่ไหนครับ");

        assertThat(reply).isEqualTo(BALLOON_REPLY);
        assertThat(userState.getCurrentState()).isEqualTo("STEP_8_DEVICE_PHOTOS");
        verify(lineMessageService, never()).sendEmergencyCard(
                anyString(), anyString(), anyString(), anyString(), anyString(), anyString());
    }

    @Test
    void midFlowAnswerContainingInstalmentWordIsNotReset() {
        UserState userState = givenState("STEP_8_DEVICE_PHOTOS", "ผ่อนบอลลูน");

        String reply = manager.handleTextMessage(USER_ID, "ไม่ติดผ่อนครับ");

        assertThat(reply).isEqualTo(BALLOON_REPLY);
        assertThat(userState.getCurrentState()).isEqualTo("STEP_8_DEVICE_PHOTOS");
    }

    @Test
    void icloudButtonTapStartsIcloudScreeningEvenWhileBalloonFlowIsInProgress() {
        // กดปุ่มจากการ์ด = ตั้งใจเปลี่ยนบริการชัดเจน ต้องรับเสมอ
        UserState userState = givenState("STEP_8_DEVICE_PHOTOS", "ผ่อนบอลลูน");

        String reply = manager.handleTextMessage(USER_ID, "สนใจจำนำ iCloud");

        assertThat(reply).isEqualTo(ICLOUD_REPLY);
        assertThat(userState.getServiceName()).isEqualTo("จำนำ iCloud");
        assertThat(userState.getCurrentState()).isEqualTo("STEP_1_INFO");
        assertThat(userState.getPreviousState()).isNull();
        verify(icloudHandler).processMessage(userState, "สนใจจำนำ iCloud");
        verify(balloonHandler, never()).processMessage(any(UserState.class), anyString());
        verifyNoAdminCard();
    }

    @Test
    void icloudButtonTapRestartsScreeningEvenWhileBotIsPaused() {
        // เหมือนปุ่มบอลลูน: กดปุ่มแล้วต้องไม่เงียบ แม้ state ค้างอยู่ที่ ADMIN_MODE
        UserState userState = givenState("ADMIN_MODE", "จำนำ iCloud");

        String reply = manager.handleTextMessage(USER_ID, "สนใจจำนำ iCloud");

        assertThat(reply).isEqualTo(ICLOUD_REPLY);
        assertThat(userState.getCurrentState()).isEqualTo("STEP_1_INFO");
        verifyNoAdminCard();
    }

    @Test
    void pawnRequestWhenIdleStartsIcloudScreeningWithoutAdminCard() {
        UserState userState = givenState(null, null);

        String reply = manager.handleTextMessage(USER_ID, "อยากจำนำไอคลาวด์ครับ");

        assertThat(reply).isEqualTo(ICLOUD_REPLY);
        assertThat(userState.getServiceName()).isEqualTo("จำนำ iCloud");
        verify(balloonHandler, never()).processMessage(any(UserState.class), anyString());
        verify(aiChatService, never()).generateResponse(anyString(), anyString());
        verifyNoAdminCard();
    }

    @Test
    void answersInsideIcloudFlowAreRoutedToIcloudHandlerNotReset() {
        // กลาง flow จำนำ iCloud ลูกค้าตอบคำที่มี "จำนำ" / "สนใจ" ต้องไม่ถูกรีเซ็ตหรือดึงไปผ่อนบอลลูน
        UserState userState = givenState("STEP_8_DEVICE_PHOTOS", "จำนำ iCloud");

        assertThat(manager.handleTextMessage(USER_ID, "ไม่ได้จำนำที่ไหนครับ")).isEqualTo(ICLOUD_REPLY);
        assertThat(manager.handleTextMessage(USER_ID, "สนใจครับ ไม่ติดผ่อน")).isEqualTo(ICLOUD_REPLY);
        assertThat(userState.getCurrentState()).isEqualTo("STEP_8_DEVICE_PHOTOS");
        assertThat(userState.getServiceName()).isEqualTo("จำนำ iCloud");
        verify(balloonHandler, never()).processMessage(any(UserState.class), anyString());
        verifyNoAdminCard();
    }

    @Test
    void icloudStepStateIsNotTreatedAsOrphanAndRebound() {
        // ก่อนมี flow จำนำ iCloud สเต็ปที่ serviceName = จำนำ iCloud ถูกมองเป็น state กำพร้าแล้วผูกกลับไปบอลลูน
        UserState userState = givenState("STEP_5_REPAIR", "จำนำ iCloud");

        String reply = manager.handleTextMessage(USER_ID, "25");

        assertThat(reply).isEqualTo(ICLOUD_REPLY);
        assertThat(userState.getServiceName()).isEqualTo("จำนำ iCloud");
        assertThat(userState.getCurrentState()).isEqualTo("STEP_5_REPAIR");
    }

    private void verifyNoAdminCard() {
        verify(lineMessageService, never()).sendEmergencyCard(
                anyString(), anyString(), anyString(), anyString(), anyString(), anyString());
        verify(lineMessageService, never()).sendAdminApprovalCard(
                anyString(), anyString(), anyString(), anyString(), anyString(), anyString());
    }

    // ══════════════════════════════════════════════════════════
    // ริชเมนู / โหมดแอดมิน
    // ══════════════════════════════════════════════════════════

    @Test
    void richMenuTapSendsWelcomeCardWithoutTouchingFlowState() {
        UserState userState = givenState("STEP_4_AGE", "ผ่อนบอลลูน");

        String reply = manager.handleTextMessage(USER_ID, "ทันใจทันใช้");

        assertThat(reply).isNull(); // การ์ดถูก push ไปแล้ว ไม่ตอบข้อความซ้ำ
        verify(lineMessageService).sendWelcomeCard(USER_ID);
        assertThat(userState.getCurrentState()).isEqualTo("STEP_4_AGE"); // flow เดิมไม่ถูกรีเซ็ต
        verify(balloonHandler, never()).processMessage(any(UserState.class), anyString());
        verify(aiChatService, never()).generateResponse(anyString(), anyString());
    }

    @Test
    void onlyExactRichMenuTextCountsAsWelcomeTrigger() {
        // ปุ่ม "คุยกับแอดมิน" (ช่อง F ของริชเมนู) ตั้งค่าให้ส่งข้อความ "ทันใจทันใช้" — ดักที่ข้อความนี้
        assertThat(manager.isWelcomeMenuTrigger("ทันใจทันใช้")).isTrue();
        assertThat(manager.isWelcomeMenuTrigger(" ทันใจทันใช้ ")).isTrue();
        // ลูกค้าพิมพ์ขอคุยกับคนเอง ต้องไม่ถูกกลืน ให้ไปเข้า panic mode ตามเดิม
        assertThat(manager.isWelcomeMenuTrigger("ขอคุยกับแอดมินหน่อยครับ")).isFalse();
        assertThat(manager.isWelcomeMenuTrigger("แอดมินครับ")).isFalse();
        assertThat(manager.isWelcomeMenuTrigger(null)).isFalse();
    }

    @Test
    void botStaysSilentWhileAdminIsHandlingTheCase() {
        givenState("ADMIN_MODE", "ผ่อนบอลลูน");

        assertThat(manager.handleTextMessage(USER_ID, "ทันใจทันใช้")).isNull();
        assertThat(manager.handleTextMessage(USER_ID, "สอบถามหน่อยครับ")).isNull();
        verify(lineMessageService, never()).sendWelcomeCard(anyString()); // ไม่เด้งการ์ดทับตอนแอดมินคุยอยู่
        verify(aiChatService, never()).generateResponse(anyString(), anyString());
    }

    // ══════════════════════════════════════════════════════════
    // 💛 ข้อความแอดมินโชค (ลูกค้าเงียบ 20 นาที)
    // ══════════════════════════════════════════════════════════

    @Test
    void everyHandledMessageRestartsTheTwentyMinuteClock() {
        givenState("STEP_4_AGE", "ผ่อนบอลลูน");

        manager.handleTextMessage(USER_ID, "ราชบุรี");

        org.mockito.InOrder order = Mockito.inOrder(balloonHandler, userStateRepository);
        order.verify(balloonHandler).processMessage(any(UserState.class), anyString());
        // บันทึกเวลาหลัง flow ทำงานเสร็จเสมอ (UPDATE คอลัมน์เดียว ไม่ทับ state ที่ flow บันทึก)
        order.verify(userStateRepository).touchLastInteraction(org.mockito.ArgumentMatchers.eq(USER_ID), any());
    }

    @Test
    void blankMessagesDoNotTouchTheClock() {
        manager.handleTextMessage(USER_ID, "   ");

        verify(userStateRepository, never()).touchLastInteraction(anyString(), any());
    }

    @Test
    void restartKeepsTheAlreadySentFlagSoTheMessageIsNeverSentTwice() {
        UserState userState = givenState("STEP_6_FACEID", "ผ่อนบอลลูน");
        userState.setIdleNudgeSent(true);

        manager.handleTextMessage(USER_ID, "เริ่มใหม่");

        verify(userStateRepository).delete(userState);
        org.mockito.ArgumentCaptor<UserState> fresh = org.mockito.ArgumentCaptor.forClass(UserState.class);
        verify(userStateRepository).save(fresh.capture());
        assertThat(fresh.getValue().getLineUserId()).isEqualTo(USER_ID);
        assertThat(fresh.getValue().getCurrentState()).isNull();
        assertThat(fresh.getValue().getServiceName()).isNull();
        assertThat(fresh.getValue().getIdleNudgeSent()).isTrue();
    }

    @Test
    void restartBeforeTheMessageWasSentStillAllowsIt() {
        givenState("STEP_6_FACEID", "ผ่อนบอลลูน");

        manager.handleTextMessage(USER_ID, "เริ่มใหม่");

        org.mockito.ArgumentCaptor<UserState> fresh = org.mockito.ArgumentCaptor.forClass(UserState.class);
        verify(userStateRepository).save(fresh.capture());
        assertThat(fresh.getValue().getIdleNudgeSent()).isFalse();
    }

    // ══════════════════════════════════════════════════════════
    // OA ไอโฟนแลกเงิน (BOT_PROFILE=exchange) — ผ่อนบอลลูนอย่างเดียว flow เดิมทุกจุด
    // ══════════════════════════════════════════════════════════

    private static final String EXCHANGE_GROUP = "Cexchange0000000000000000000000000";

    private ChatFlowManager exchangeManager() {
        return newManager(BotProfile.of("exchange", EXCHANGE_GROUP, "", ""));
    }

    @Test
    void exchangeButtonStartsBalloonScreeningEvenWhileBotIsPaused() {
        UserState userState = givenState("ADMIN_MODE", "ผ่อนบอลลูน");

        String reply = exchangeManager().handleTextMessage(USER_ID, "สนใจไอโฟนแลกเงิน");

        assertThat(reply).isEqualTo(BALLOON_REPLY);
        assertThat(userState.getCurrentState()).isEqualTo("STEP_1_INFO");
        assertThat(userState.getServiceName()).isEqualTo("ผ่อนบอลลูน");
        verify(icloudHandler, never()).processMessage(any(UserState.class), anyString());
    }

    @Test
    void exchangeOaNeverEntersIcloudFlow() {
        ChatFlowManager exchange = exchangeManager();
        UserState userState = givenState(null, null);

        // ปุ่มจำนำ iCloud ของการ์ดร้านทันใจ (เผื่อลูกค้าพิมพ์ตาม) → เข้าบอลลูน ("สนใจ…") ไม่ใช่จำนำ iCloud
        assertThat(exchange.handleTextMessage(USER_ID, "สนใจจำนำ iCloud")).isEqualTo(BALLOON_REPLY);
        assertThat(userState.getServiceName()).isEqualTo("ผ่อนบอลลูน");

        // พิมพ์ขอจำนำเอง (ไม่ใช่คำสนใจ) → AI ตอบ (prompt ของ OA นี้บอกว่าไม่มีจำนำ iCloud) ไม่เปิด flow จำนำ
        givenState(null, null);
        assertThat(exchange.handleTextMessage(USER_ID, "อยากจำนำไอคลาวด์ครับ")).isEqualTo("คำตอบจาก AI");
        verify(icloudHandler, never()).processMessage(any(UserState.class), anyString());
    }

    @Test
    void exchangeWelcomeTriggerIsTheExchangeWord() {
        ChatFlowManager exchange = exchangeManager();
        assertThat(exchange.isWelcomeMenuTrigger("ไอโฟนแลกเงิน")).isTrue();
        assertThat(exchange.isWelcomeMenuTrigger(" ไอโฟนแลกเงิน ")).isTrue();
        assertThat(exchange.isWelcomeMenuTrigger("ทันใจทันใช้")).isFalse();   // ปุ่มริชเมนูของอีก OA

        UserState userState = givenState("STEP_4_AGE", "ผ่อนบอลลูน");
        assertThat(exchange.handleTextMessage(USER_ID, "ไอโฟนแลกเงิน")).isNull();
        verify(lineMessageService).sendWelcomeCard(USER_ID);
        assertThat(userState.getCurrentState()).isEqualTo("STEP_4_AGE");
    }

    @Test
    void exchangeWebsiteButtonMessageWithFbclidStillOpensTheWelcomeCard() {
        // ปุ่ม "เริ่มคัดกรองทาง LINE" บนเว็บ /trade-in เปิดจากแอป Facebook → LINE ได้ข้อความ + บรรทัด &fbclid=…
        givenState(null, null);
        assertThat(exchangeManager().handleTextMessage(USER_ID, "ไอโฟนแลกเงิน\n&fbclid=IwZXh0bgNhZW0CMTEAAR2abc")).isNull();
        verify(lineMessageService).sendWelcomeCard(USER_ID);
        verify(aiChatService, never()).generateResponse(anyString(), anyString());
    }

    @Test
    void exchangeAiHandoverCardGoesToExchangeAdminGroup() {
        givenState(null, null);
        when(aiChatService.generateResponse(anyString(), anyString())).thenReturn("ขออภัยครับ เดี๋ยวแอดมินดูแลต่อ [CALL_ADMIN]");

        String reply = exchangeManager().handleTextMessage(USER_ID, "ส่งของต่างประเทศได้ไหม");

        assertThat(reply).doesNotContain("[CALL_ADMIN]");
        verify(lineMessageService).sendEmergencyCard(Mockito.eq(EXCHANGE_GROUP), anyString(), anyString(), anyString(), Mockito.eq(USER_ID), anyString());
    }

    @Test
    void extraWelcomeTriggersFromEnv() {
        ChatFlowManager m = newManager(BotProfile.of("default", "", "", " เมนูหลัก , ทักแอดมิน "));
        assertThat(m.isWelcomeMenuTrigger("ทันใจทันใช้")).isTrue();
        assertThat(m.isWelcomeMenuTrigger("เมนูหลัก")).isTrue();
        assertThat(m.isWelcomeMenuTrigger("ทักแอดมิน")).isTrue();
    }
}
