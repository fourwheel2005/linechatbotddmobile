package com.example.linechatbotddmobile.service.flow;

import com.example.linechatbotddmobile.dto.ExtractedData;
import com.example.linechatbotddmobile.entity.UserState;
import com.example.linechatbotddmobile.repository.UserStateRepository;
import com.example.linechatbotddmobile.service.ai.AiDataExtractorService;
import com.example.linechatbotddmobile.service.ai.AiScreeningService;
import com.example.linechatbotddmobile.service.ai.AiScreeningService.ScreeningAnswer;
import com.example.linechatbotddmobile.service.ai.AiScreeningService.ScreeningType;
import com.example.linechatbotddmobile.service.line.LineMessageService;
import com.example.linechatbotddmobile.util.ChatReply;
import com.example.linechatbotddmobile.util.IphoneModelPolicy;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.Mockito;

import java.time.LocalDateTime;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoMoreInteractions;
import static org.mockito.Mockito.when;

/**
 * เทสต์ flow คัดกรอง "จำนำ iCloud" ตามสคริปต์แชทของแอดมิน
 *
 * Requirement จากทางร้าน:
 *   1) ใช้ข้อความตามภาพแชทแอดมิน: ทักทาย → (รุ่น กี่กิ๊ก / จังหวัด / อายุ) → (เคยซ่อม / ชำรุด)
 *      → (ติดผ่อน / ติดจำนำไอคราว / ติดรีไฟแนนซ์) → ขอแคปการตั้งค่าหน้าหลัก + รูปรอบเครื่อง พร้อมรูปคู่มือ 2 รูป
 *   2) ขอรูปแล้วจบเลย ไม่ต้องให้ลูกค้าพิมพ์ "ครบแล้ว"
 *   3) ไม่ส่งการ์ดแจ้งเตือนให้แอดมินเลย — แอดมินเข้ามาดูแชทเอง
 *
 * ทุกเทสต์ตรวจท้ายสุด (tearDown) ว่าไม่มีการ์ดใดๆ ถูกส่งออกไป
 */
class IcloudFlowServiceTests {

    private static final String USER_ID = "U-icloud";

    private UserStateRepository userStateRepository;
    private LineMessageService lineMessageService;
    private AiDataExtractorService aiDataExtractorService;
    private AiScreeningService aiScreeningService;
    private IcloudFlowService service;

    @BeforeEach
    void setUp() {
        userStateRepository = Mockito.mock(UserStateRepository.class);
        lineMessageService = Mockito.mock(LineMessageService.class);
        aiDataExtractorService = Mockito.mock(AiDataExtractorService.class);
        aiScreeningService = Mockito.mock(AiScreeningService.class);
        extractorReturns(nothing());
        when(lineMessageService.trySendTextWithImages(anyString(), anyString(), anyList())).thenReturn(true);

        service = new IcloudFlowService(userStateRepository, lineMessageService, aiDataExtractorService, aiScreeningService);
    }

    @AfterEach
    void noAdminCardIsEverSent() {
        verify(lineMessageService, never()).sendAdminApprovalCard(anyString(), anyString(), anyString(), anyString(), anyString(), anyString());
        verify(lineMessageService, never()).sendEmergencyCard(anyString(), anyString(), anyString(), anyString(), anyString(), anyString());
        verify(lineMessageService, never()).sendSuccessCard(anyString(), anyString(), anyString(), anyString(), anyString(), anyString());
    }

    @Test
    void supportsOnlyIcloudService() {
        assertThat(service.supports("จำนำ iCloud")).isTrue();
        assertThat(service.supports("ผ่อนบอลลูน")).isFalse();
        assertThat(service.supports("")).isFalse();
        assertThat(service.supports(null)).isFalse();
        assertThat(service.getServiceName()).isEqualTo("จำนำ iCloud");
    }

    // ══════════════════════════════════════════════════════════
    // ข้อความตรงตามภาพแชทแอดมินทุกตัวอักษร
    // ══════════════════════════════════════════════════════════

    @Test
    void scriptTextMatchesTheAdminChatExactly() {
        assertThat(IcloudFlowService.GREETING)
                .isEqualTo("สวัสดีครับผม🙏🏻😊 แอดมินขออนุญาตถามรายละเอียดต่างๆ เพื่อคัดกรองและพาทำขั้นตอนนะครับผม");
        assertThat(IcloudFlowService.CONDITION_QUESTION)
                .isEqualTo("😊เครื่องเคยซ่อมมั้ยครับ\n😊เครื่องมีการชำรุดมั้ยครับ");
        assertThat(IcloudFlowService.INSTALLMENT_QUESTION)
                .isEqualTo("👉🏻เครื่องลูกค้าติดผ่อนร้านไหมครับ\n👉🏻ติดจำนำไอคราว ติดรีไฟแนนซ์ไหมครับ🙏🏻💕");
        assertThat(IcloudFlowService.PHOTO_REQUEST)
                .isEqualTo("รบกวนลูกค้าแคปการตั้งค่าหน้าหลัก และถ่ายรูปรอบเครื่องส่งแอดมินนะครับผม 📱☺️");
    }

    @Test
    void greetingIsTwoBubblesLikeTheAdminChat() {
        UserState user = newUser("STEP_1_INFO");

        String reply = service.processMessage(user, "สนใจจำนำ iCloud");

        assertThat(ChatReply.split(reply)).containsExactly(
                "สวัสดีครับผม🙏🏻😊 แอดมินขออนุญาตถามรายละเอียดต่างๆ เพื่อคัดกรองและพาทำขั้นตอนนะครับผม",
                "👉🏻ลูกค้าใช้ไอโฟนรุ่นไหน กี่กิ๊กครับ\n\n👉🏻ลูกค้าอยู่จังหวัดอะไรครับ\n\n👉🏻 ลูกค้าอายุเท่าไหร่ครับ");
        assertThat(user.getCurrentState()).isEqualTo("STEP_2_CAPACITY");
    }

    // ══════════════════════════════════════════════════════════
    // ทางหลัก
    // ══════════════════════════════════════════════════════════

    @Test
    void happyPathEndsRightAfterAskingForPhotosWithNoDoneStepAndNoCard() {
        UserState user = newUser("STEP_1_INFO");
        service.processMessage(user, "สนใจจำนำ iCloud");

        // ลูกค้าตอบรวดเดียวครบ 4 ข้อ → ถามเรื่องซ่อม/ชำรุดทันที
        extractorReturns(new ExtractedData("15 Pro Max", 25, "256GB", "ราชบุรี"));
        String reply = service.processMessage(user, "15 pro max 256 ราชบุรี 25");
        assertThat(reply).isEqualTo(IcloudFlowService.CONDITION_QUESTION);
        assertThat(user.getDeviceModel()).isEqualTo("15 Pro Max");
        assertThat(user.getCapacity()).isEqualTo("256GB");
        assertThat(user.getProvince()).isEqualTo("ราชบุรี");
        assertThat(user.getAge()).isEqualTo(25);
        assertThat(user.getCurrentState()).isEqualTo("STEP_6_FACEID");

        // ไม่เคยซ่อม ไม่ชำรุด → ถามติดผ่อน/จำนำ/รีไฟแนนซ์
        screeningReturns(ScreeningType.CONDITION, ScreeningAnswer.NO);
        reply = service.processMessage(user, "ไม่เคยซ่อม ไม่ชำรุดครับ");
        assertThat(reply).isEqualTo(IcloudFlowService.INSTALLMENT_QUESTION);
        assertThat(user.getCurrentState()).isEqualTo("STEP_8_DEVICE_PHOTOS");

        // ไม่ติดอะไร → ขอแคปตั้งค่า + รูปรอบเครื่อง (push ข้อความก่อน ตามด้วยรูปกระจก แล้วรูปรอบเครื่อง) แล้วจบเลย
        screeningReturns(ScreeningType.INSTALLMENT, ScreeningAnswer.NO);
        reply = service.processMessage(user, "ไม่ติดครับ");
        assertThat(reply).isNull(); // ข้อความไปกับ push แล้ว ไม่ตอบซ้ำ
        verify(lineMessageService).trySendTextWithImages(USER_ID, IcloudFlowService.PHOTO_REQUEST, List.of(
                IcloudFlowService.MIRROR_PHOTO_GUIDE_IMAGE_URL,
                IcloudFlowService.DEVICE_PHOTO_EXAMPLE_IMAGE_URL));
        assertThat(user.getCurrentState()).isEqualTo("ADMIN_MODE");
        assertThat(user.getFollowUpReminderStartedAt()).isNull();

        // ลูกค้าส่งรูป / พิมพ์ครบแล้ว → บอทเงียบ ให้แอดมินดูเอง (ไม่มีขั้น "ครบแล้ว")
        assertThat(service.processMessage(user, "[รูปภาพ]")).isNull();
        assertThat(service.processMessage(user, "ครบแล้วครับ")).isNull();
        assertThat(user.getCurrentState()).isEqualTo("ADMIN_MODE");

        verify(lineMessageService).trySendTextWithImages(anyString(), anyString(), anyList());
        verifyNoMoreInteractions(lineMessageService);
    }

    @Test
    void photoRequestFallsBackToReplyWhenPushFails() {
        when(lineMessageService.trySendTextWithImages(anyString(), anyString(), anyList())).thenReturn(false);
        screeningReturns(ScreeningType.INSTALLMENT, ScreeningAnswer.NO);
        UserState user = newUser("STEP_8_DEVICE_PHOTOS");

        String reply = service.processMessage(user, "ไม่ติดครับ");

        assertThat(reply).isEqualTo(IcloudFlowService.PHOTO_REQUEST);
        assertThat(user.getCurrentState()).isEqualTo("ADMIN_MODE");
    }

    // ══════════════════════════════════════════════════════════
    // ข้อมูลพื้นฐาน 4 ข้อ ตอบแยกหลายข้อความได้
    // ══════════════════════════════════════════════════════════

    @Test
    void answersSpreadOverSeveralMessagesAreCollectedAndOnlyMissingOnesAreAsked() {
        UserState user = newUser("STEP_2_CAPACITY");

        extractorReturns(new ExtractedData("14 Pro", 0, "unknown", "unknown"));
        String reply = service.processMessage(user, "14 pro");
        // ได้รุ่นแล้ว → ถามความจุอย่างเดียว ไม่ทวนชื่อรุ่น
        assertThat(reply).isEqualTo("👉 ความจุ **กี่ GB** ครับผม? (เช่น 128, 256, 512)"
                + "\n\n👉🏻ลูกค้าอยู่จังหวัดอะไรครับ"
                + "\n\n👉🏻 ลูกค้าอายุเท่าไหร่ครับ");
        assertThat(reply).doesNotContain("14 Pro").doesNotContain("รุ่น");
        assertThat(user.getCurrentState()).isEqualTo("STEP_2_CAPACITY");

        extractorReturns(new ExtractedData("unknown", 0, "128GB", "เชียงใหม่"));
        reply = service.processMessage(user, "128 เชียงใหม่");
        assertThat(reply).isEqualTo("👉🏻 ลูกค้าอายุเท่าไหร่ครับ");

        extractorReturns(new ExtractedData("unknown", 30, "unknown", "unknown"));
        reply = service.processMessage(user, "30");
        assertThat(reply).isEqualTo(IcloudFlowService.CONDITION_QUESTION);
        assertThat(user.getDeviceModel()).isEqualTo("14 Pro");
        assertThat(user.getCapacity()).isEqualTo("128GB");
        assertThat(user.getProvince()).isEqualTo("เชียงใหม่");
        assertThat(user.getAge()).isEqualTo(30);
    }

    @Test
    void onlyCapacityMissingAsksJustTheCapacityQuestion() {
        UserState user = newUser("STEP_2_CAPACITY");

        extractorReturns(new ExtractedData("14 Pro Max", 25, "unknown", "ราชบุรี"));
        String reply = service.processMessage(user, "14 pro max ราชบุรี 25");

        assertThat(reply).isEqualTo("👉 ความจุ **กี่ GB** ครับผม? (เช่น 128, 256, 512)");
        assertThat(user.getDeviceModel()).isEqualTo("14 Pro Max");
    }

    @Test
    void laterMessagesDoNotOverwriteWhatWasAlreadyCollected() {
        UserState user = newUser("STEP_2_CAPACITY");
        user.setDeviceModel("15");
        user.setCapacity("256GB");

        extractorReturns(new ExtractedData("16", 0, "512GB", "ราชบุรี"));
        service.processMessage(user, "ราชบุรี");

        assertThat(user.getDeviceModel()).isEqualTo("15");
        assertThat(user.getCapacity()).isEqualTo("256GB");
        assertThat(user.getProvince()).isEqualTo("ราชบุรี");
    }

    @Test
    void restartingTheFlowClearsDataFromThePreviousConversation() {
        UserState user = newUser("STEP_1_INFO");
        user.setDeviceModel("13");
        user.setCapacity("128GB");
        user.setProvince("ชลบุรี");
        user.setAge(40);

        service.processMessage(user, "สนใจจำนำ iCloud");

        assertThat(user.getDeviceModel()).isNull();
        assertThat(user.getCapacity()).isNull();
        assertThat(user.getProvince()).isNull();
        assertThat(user.getAge()).isNull();
    }

    @Test
    void nothingUsefulTwiceHandsOverWithoutCard() {
        UserState user = newUser("STEP_2_CAPACITY");

        String reply = service.processMessage(user, "อะไรนะครับ");
        assertThat(reply).contains("รบกวนลูกค้าแจ้งข้อมูลตามนี้").contains("กี่กิ๊ก");
        assertThat(user.getRetryCount()).isEqualTo(1);

        service.processMessage(user, "[รูปภาพ]");
        assertThat(user.getCurrentState()).isEqualTo("ADMIN_MODE");
        assertThat(user.getPreviousState()).isEqualTo("STEP_2_CAPACITY");
    }

    @Test
    void partialProgressResetsTheRetryCounter() {
        UserState user = newUser("STEP_2_CAPACITY");
        user.setRetryCount(1);

        extractorReturns(new ExtractedData("unknown", 0, "unknown", "ราชบุรี"));
        service.processMessage(user, "ราชบุรีครับ");

        assertThat(user.getRetryCount()).isZero();
        assertThat(user.getCurrentState()).isEqualTo("STEP_2_CAPACITY");
    }

    @Test
    void modelBelowIphone13IsRefused() {
        UserState user = newUser("STEP_2_CAPACITY");

        String reply = service.processMessage(user, "iPhone 12 128 ราชบุรี 25");

        assertThat(reply).isEqualTo(IphoneModelPolicy.UNSUPPORTED_BELOW_IPHONE_13_MESSAGE);
        assertThat(user.getDeviceModel()).isNull();
    }

    @Test
    void modelIsReadFromTheRawMessageWhenAiFails() {
        UserState user = newUser("STEP_2_CAPACITY");

        service.processMessage(user, "14 พลัส");

        assertThat(user.getDeviceModel()).isEqualTo("14 Plus");
    }

    @Test
    void ageWithYearsIsNotMistakenForIphone18WhenAiFails() {
        UserState user = newUser("STEP_2_CAPACITY");

        service.processMessage(user, "18 ปี");

        assertThat(user.getDeviceModel()).isNull();
        assertThat(user.getAge()).isEqualTo(18);
    }

    // ══════════════════════════════════════════════════════════
    // อายุ
    // ══════════════════════════════════════════════════════════

    @ParameterizedTest
    @ValueSource(ints = {17, 56})
    void ageOutsideEighteenToFiftyFiveHandsOverWithoutCard(int age) {
        extractorReturns(new ExtractedData("unknown", age, "unknown", "unknown"));
        UserState user = newUser("STEP_2_CAPACITY");

        String reply = service.processMessage(user, "อายุ " + age);

        assertThat(reply).contains("18 - 55 ปี");
        assertThat(user.getCurrentState()).isEqualTo("ADMIN_MODE");
    }

    @ParameterizedTest
    @ValueSource(ints = {18, 55})
    void ageOnTheBoundaryIsAccepted(int age) {
        extractorReturns(new ExtractedData("unknown", age, "unknown", "unknown"));
        UserState user = newUser("STEP_2_CAPACITY");

        service.processMessage(user, "อายุ " + age);

        assertThat(user.getAge()).isEqualTo(age);
        assertThat(user.getCurrentState()).isEqualTo("STEP_2_CAPACITY");
    }

    @Test
    void ageFallbackWhenAiFailsOnlyTrustsUnambiguousNumbers() {
        assertThat(ageReadFrom("25")).isEqualTo(25);
        assertThat(ageReadFrom("อายุ ๓๐ ครับ")).isEqualTo(30);   // เลขไทย
        assertThat(ageReadFrom("32ปี")).isEqualTo(32);
        assertThat(ageReadFrom("15")).isNull();                  // 11-18 อาจเป็นเลขรุ่น → ถามใหม่ ไม่เดา
        assertThat(ageReadFrom("ใช้มา 2 ปี")).isNull();           // ไม่ใช่อายุ
        assertThat(ageReadFrom("256")).isNull();                 // ความจุ ไม่ใช่อายุ
    }

    // ══════════════════════════════════════════════════════════
    // เคยซ่อม / ชำรุด
    // ══════════════════════════════════════════════════════════

    @Test
    void repairedOrDamagedDeviceHandsOverWithoutCard() {
        screeningReturns(ScreeningType.CONDITION, ScreeningAnswer.YES);
        UserState user = newUser("STEP_6_FACEID");

        String reply = service.processMessage(user, "จอแตกนิดหน่อยครับ");

        assertThat(reply).contains("สภาพเครื่อง");
        assertThat(user.getCurrentState()).isEqualTo("ADMIN_MODE");
        assertThat(user.getPreviousState()).isEqualTo("STEP_6_FACEID");
    }

    @Test
    void unclearConditionAnswerIsAskedAgainThenHandedOver() {
        screeningReturns(ScreeningType.CONDITION, ScreeningAnswer.UNCLEAR);
        UserState user = newUser("STEP_6_FACEID");

        assertThat(service.processMessage(user, "ไม่แน่ใจ")).contains("ชัดๆ");
        assertThat(user.getCurrentState()).isEqualTo("STEP_6_FACEID");

        service.processMessage(user, "จำไม่ได้");
        assertThat(user.getCurrentState()).isEqualTo("ADMIN_MODE");
    }

    // ══════════════════════════════════════════════════════════
    // ติดผ่อน / จำนำ / รีไฟแนนซ์
    // ══════════════════════════════════════════════════════════

    @Test
    void installmentPawnOrRefinanceHandsOverWithoutAskingForPhotos() {
        screeningReturns(ScreeningType.INSTALLMENT, ScreeningAnswer.YES);
        UserState user = newUser("STEP_8_DEVICE_PHOTOS");

        String reply = service.processMessage(user, "ติดรีไฟแนนซ์อยู่ครับ");

        assertThat(reply).contains("รีไฟแนนซ์");
        assertThat(user.getCurrentState()).isEqualTo("ADMIN_MODE");
        verify(lineMessageService, never()).trySendTextWithImages(anyString(), anyString(), anyList());
    }

    // ══════════════════════════════════════════════════════════
    // ลูกค้าที่ค้างอยู่กับ flow เวอร์ชันก่อน (ถามทีละข้อ) ตอน deploy
    // ══════════════════════════════════════════════════════════

    @Test
    void legacyStepWaitingForAgeContinuesWithTheNewScript() {
        UserState user = newUser("STEP_5_REPAIR");
        user.setDeviceModel("15");
        user.setCapacity("128GB");
        user.setProvince("ราชบุรี");

        extractorReturns(new ExtractedData("unknown", 28, "unknown", "unknown"));
        String reply = service.processMessage(user, "28");

        assertThat(reply).isEqualTo(IcloudFlowService.CONDITION_QUESTION);
    }

    @Test
    void legacyFaceIdStepSkipsToTheInstallmentQuestion() {
        UserState user = newUser("STEP_7_INSTALLMENT");

        String reply = service.processMessage(user, "ปกติครับ");

        assertThat(reply).isEqualTo(IcloudFlowService.INSTALLMENT_QUESTION);
        assertThat(user.getCurrentState()).isEqualTo("STEP_8_DEVICE_PHOTOS");
    }

    @Test
    void legacyPhotoStepGoesQuietForTheAdminAndClearsTheReminder() {
        UserState user = newUser("STEP_9_SETTINGS_PHOTO");
        user.setFollowUpReminderStartedAt(LocalDateTime.now());

        assertThat(service.processMessage(user, "ครบแล้ว")).isNull();
        assertThat(user.getCurrentState()).isEqualTo("ADMIN_MODE");
        assertThat(user.getFollowUpReminderStartedAt()).isNull();
    }

    // ══════════════════════════════════════════════════════════
    // กรณีพิเศษ
    // ══════════════════════════════════════════════════════════

    @Test
    void panicWordPausesTheBotWithoutCard() {
        UserState user = newUser("STEP_6_FACEID");

        String reply = service.processMessage(user, "ขอคุยกับคนหน่อย");

        assertThat(reply).contains("แอดมิน");
        assertThat(user.getCurrentState()).isEqualTo("ADMIN_MODE");
        assertThat(user.getPreviousState()).isEqualTo("STEP_6_FACEID");
    }

    @Test
    void unknownStateRestartsTheScreening() {
        UserState user = newUser("STEP_6_MONTH_SELECTION");

        String reply = service.processMessage(user, "12");

        assertThat(ChatReply.split(reply)).first().isEqualTo(IcloudFlowService.GREETING);
        assertThat(user.getCurrentState()).isEqualTo("STEP_2_CAPACITY");
    }

    @Test
    void botStaysSilentWhileAdminIsHandling() {
        UserState user = newUser("ADMIN_MODE");

        assertThat(service.processMessage(user, "ขอคุยกับแอดมิน")).isNull();
        assertThat(user.getCurrentState()).isEqualTo("ADMIN_MODE");
    }

    // --- helpers ---

    private Integer ageReadFrom(String message) {
        extractorReturns(nothing());
        UserState user = newUser("STEP_2_CAPACITY");
        user.setDeviceModel("15");
        user.setCapacity("128GB");
        service.processMessage(user, message);
        return user.getAge();
    }

    private static ExtractedData nothing() {
        return new ExtractedData("unknown", 0, "unknown", "unknown");
    }

    private void extractorReturns(ExtractedData data) {
        when(aiDataExtractorService.extractInfo(anyString(), any())).thenReturn(data);
    }

    private void screeningReturns(ScreeningType type, ScreeningAnswer answer) {
        when(aiScreeningService.interpret(Mockito.eq(type), anyString())).thenReturn(answer);
    }

    private static UserState newUser(String state) {
        UserState user = new UserState();
        user.setLineUserId(USER_ID);
        user.setServiceName("จำนำ iCloud");
        user.setCurrentState(state);
        user.setRetryCount(0);
        return user;
    }
}
