package com.example.linechatbotddmobile.service.flow;

import com.example.linechatbotddmobile.dto.ExtractedData;
import com.example.linechatbotddmobile.entity.UserState;
import com.example.linechatbotddmobile.repository.UserStateRepository;
import com.example.linechatbotddmobile.service.ai.AiDataExtractorService;
import com.example.linechatbotddmobile.service.ai.AiScreeningService;
import com.example.linechatbotddmobile.service.ai.AiScreeningService.ScreeningAnswer;
import com.example.linechatbotddmobile.service.ai.AiScreeningService.ScreeningType;
import com.example.linechatbotddmobile.service.line.LineMessageService;
import com.example.linechatbotddmobile.util.IphoneModelPolicy;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.Mockito;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoMoreInteractions;
import static org.mockito.Mockito.when;

/**
 * เทสต์ flow คัดกรอง "จำนำ iCloud"
 *
 * Requirement จากทางร้าน:
 *   1) คัดกรองเหมือนผ่อนบอลลูน: รุ่น → ความจุ → จังหวัด → อายุ → ประวัติซ่อม → Face ID → ติดผ่อน/iCloud → รูปรอบเครื่อง
 *   2) คัดกรอง "ถึงแค่รูปรอบเครื่อง" แล้วจบ (ไม่มีขั้นแคปหน้าตั้งค่า / ชื่อ / ราคา)
 *   3) "ไม่ส่งการ์ดแจ้งเตือนให้แอดมิน" เลย — แอดมินเข้ามาดูแชทและจัดการเอง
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
        when(aiDataExtractorService.extractInfo(anyString(), any()))
                .thenReturn(new ExtractedData("unknown", 0, "unknown", "unknown"));

        service = new IcloudFlowService(userStateRepository, lineMessageService, aiDataExtractorService, aiScreeningService);
    }

    @AfterEach
    void noAdminCardIsEverSent() {
        verify(lineMessageService, never()).sendAdminApprovalCard(anyString(), anyString(), anyString(), anyString(), anyString(), anyString());
        verify(lineMessageService, never()).sendEmergencyCard(anyString(), anyString(), anyString(), anyString(), anyString(), anyString());
        verify(lineMessageService, never()).sendSuccessCard(anyString(), anyString(), anyString(), anyString(), anyString(), anyString());
    }

    // ══════════════════════════════════════════════════════════
    // ตัวตนของ flow
    // ══════════════════════════════════════════════════════════

    @Test
    void supportsOnlyIcloudService() {
        assertThat(service.supports("จำนำ iCloud")).isTrue();
        assertThat(service.supports("ผ่อนบอลลูน")).isFalse();
        assertThat(service.supports("")).isFalse();
        assertThat(service.supports(null)).isFalse();
        // ห้ามเปลี่ยน — ChatFlowManager / ปุ่มการ์ด / toServiceCode อ้างชื่อนี้
        assertThat(service.getServiceName()).isEqualTo("จำนำ iCloud");
    }

    // ══════════════════════════════════════════════════════════
    // ทางหลัก: คัดกรองครบจนถึงรูปรอบเครื่อง แล้วจบโดยไม่ส่งการ์ด
    // ══════════════════════════════════════════════════════════

    @Test
    void happyPathScreensUpToDevicePhotosAndStopsWithoutAnyAdminCard() {
        UserState user = newUser("STEP_1_INFO");

        // 1) ทักทาย → ถามรุ่น
        String reply = service.processMessage(user, "สนใจจำนำ iCloud");
        assertThat(reply).contains("จำนำ iCloud").contains("รุ่นไหน");
        assertThat(user.getCurrentState()).isEqualTo("STEP_2_CAPACITY");

        // 2) รุ่น → ถามความจุ
        extractorReturns(new ExtractedData("15 Pro Max", 0, "unknown", "unknown"));
        reply = service.processMessage(user, "15 pro max");
        assertThat(reply).contains("iPhone 15 Pro Max").contains("กี่ GB");
        assertThat(user.getDeviceModel()).isEqualTo("15 Pro Max");
        assertThat(user.getCurrentState()).isEqualTo("STEP_3_PROVINCE");

        // 3) ความจุ → ถามจังหวัด
        extractorReturns(new ExtractedData("unknown", 0, "256GB", "unknown"));
        reply = service.processMessage(user, "256");
        assertThat(reply).contains("256GB").contains("จังหวัด");
        assertThat(user.getCapacity()).isEqualTo("256GB");
        assertThat(user.getCurrentState()).isEqualTo("STEP_4_AGE");

        // 4) จังหวัด → ถามอายุ
        extractorReturns(new ExtractedData("unknown", 0, "unknown", "ราชบุรี"));
        reply = service.processMessage(user, "ราชบุรี");
        assertThat(reply).contains("ราชบุรี").contains("อายุ");
        assertThat(user.getProvince()).isEqualTo("ราชบุรี");
        assertThat(user.getCurrentState()).isEqualTo("STEP_5_REPAIR");

        // 5) อายุ → ถามประวัติซ่อม
        extractorReturns(new ExtractedData("unknown", 25, "unknown", "unknown"));
        reply = service.processMessage(user, "25");
        assertThat(reply).contains("25 ปี").contains("แกะซ่อม");
        assertThat(user.getCurrentState()).isEqualTo("STEP_6_FACEID");

        // 6) ไม่เคยซ่อม → ถาม Face ID
        screeningReturns(ScreeningType.REPAIR, ScreeningAnswer.NO);
        reply = service.processMessage(user, "ไม่เคยครับ");
        assertThat(reply).contains("Face ID");
        assertThat(user.getCurrentState()).isEqualTo("STEP_7_INSTALLMENT");

        // 7) Face ID ปกติ → ถามติดผ่อน/ติด iCloud ร้านอื่น
        screeningReturns(ScreeningType.FACE_ID, ScreeningAnswer.YES);
        reply = service.processMessage(user, "ปกติครับ");
        assertThat(reply).contains("ติดผ่อน").contains("iCloud");
        assertThat(user.getCurrentState()).isEqualTo("STEP_8_DEVICE_PHOTOS");

        // 8) ไม่ติด → ขอรูปรอบเครื่อง + ส่งรูปตัวอย่าง 2 รูป
        screeningReturns(ScreeningType.INSTALLMENT, ScreeningAnswer.NO);
        reply = service.processMessage(user, "ไม่ติดครับ");
        assertThat(reply).contains("ถ่ายรูปรอบเครื่อง 4-5 รูป");
        assertThat(user.getCurrentState()).isEqualTo("STEP_9_SETTINGS_PHOTO");
        assertThat(user.getFollowUpReminderStartedAt()).isNotNull(); // เปิดตัวเตือนลูกค้าเงียบระหว่างรอรูป
        verify(lineMessageService).sendImages(USER_ID, List.of(
                IcloudFlowService.DEVICE_PHOTO_EXAMPLE_IMAGE_URL,
                IcloudFlowService.MIRROR_PHOTO_GUIDE_IMAGE_URL));

        // 9) ลูกค้าทยอยส่งรูป → รับทราบ ยังรอต่อ
        reply = service.processMessage(user, "[รูปภาพ]");
        assertThat(reply).contains("ได้รับรูปแล้ว").contains("ครบแล้ว");
        assertThat(user.getCurrentState()).isEqualTo("STEP_9_SETTINGS_PHOTO");

        // 10) ส่งครบ → จบการคัดกรอง พักบอทให้แอดมินดูเอง
        reply = service.processMessage(user, "ครบแล้วครับ");
        assertThat(reply).contains("ได้รับรูปรอบเครื่องเรียบร้อย").contains("แอดมิน");
        assertThat(user.getCurrentState()).isEqualTo("ADMIN_MODE");
        assertThat(user.getFollowUpReminderStartedAt()).isNull(); // จบแล้ว ไม่ต้องเตือนลูกค้าอีก

        // ไม่มีขั้นต่อจากรูปรอบเครื่อง: บอทเงียบ ไม่ถามแคปตั้งค่า / ชื่อ / ราคา
        assertThat(service.processMessage(user, "[รูปภาพ]")).isNull();
        assertThat(service.processMessage(user, "ต้องทำอะไรต่อครับ")).isNull();
        assertThat(user.getCurrentState()).isEqualTo("ADMIN_MODE");

        // การติดต่อลูกค้าทั้งหมดของ flow = รูปตัวอย่างชุดเดียว (ไม่มีการ์ดใดๆ)
        verify(lineMessageService).sendImages(anyString(), any());
        verifyNoMoreInteractions(lineMessageService);
    }

    @Test
    void textOtherThanDoneWhileWaitingForPhotosIsRetriedThenHandedOverSilently() {
        UserState user = newUser("STEP_9_SETTINGS_PHOTO");

        String reply = service.processMessage(user, "เดี๋ยวนะครับ");
        assertThat(reply).contains("รอรูปรอบเครื่อง");
        assertThat(user.getCurrentState()).isEqualTo("STEP_9_SETTINGS_PHOTO");
        assertThat(user.getRetryCount()).isEqualTo(1);

        reply = service.processMessage(user, "ยังหาไม่เจอ");
        assertThat(reply).contains("แอดมิน");
        assertThat(user.getCurrentState()).isEqualTo("ADMIN_MODE");
        assertThat(user.getPreviousState()).isEqualTo("STEP_9_SETTINGS_PHOTO");
    }

    @ParameterizedTest
    @ValueSource(strings = {"ครบแล้ว", "ส่งแล้วครับ", "เรียบร้อยค่ะ"})
    void anyDoneWordFinishesThePhotoStep(String doneMessage) {
        UserState user = newUser("STEP_9_SETTINGS_PHOTO");

        service.processMessage(user, doneMessage);

        assertThat(user.getCurrentState()).isEqualTo("ADMIN_MODE");
    }

    // ══════════════════════════════════════════════════════════
    // ไม่ผ่านเกณฑ์ → พักบอท (ADMIN_MODE) + บอกลูกค้ารอแอดมิน โดยไม่ส่งการ์ด
    // ══════════════════════════════════════════════════════════

    @ParameterizedTest
    @ValueSource(ints = {17, 56})
    void ageOutsideEighteenToFiftyFiveHandsOverWithoutCard(int age) {
        extractorReturns(new ExtractedData("unknown", age, "unknown", "unknown"));
        UserState user = newUser("STEP_5_REPAIR");

        String reply = service.processMessage(user, String.valueOf(age));

        assertThat(reply).contains("18 - 55 ปี");
        assertThat(user.getCurrentState()).isEqualTo("ADMIN_MODE");
        assertThat(user.getPreviousState()).isEqualTo("STEP_5_REPAIR");
    }

    @ParameterizedTest
    @ValueSource(ints = {18, 55})
    void ageOnTheBoundaryPasses(int age) {
        extractorReturns(new ExtractedData("unknown", age, "unknown", "unknown"));
        UserState user = newUser("STEP_5_REPAIR");

        service.processMessage(user, String.valueOf(age));

        assertThat(user.getCurrentState()).isEqualTo("STEP_6_FACEID");
    }

    @Test
    void ageFallsBackToDigitsInTheMessageWhenAiReturnsZero() {
        UserState user = newUser("STEP_5_REPAIR");

        service.processMessage(user, "อายุ 30 ครับ");

        assertThat(user.getCurrentState()).isEqualTo("STEP_6_FACEID");
    }

    @Test
    void repairedDeviceHandsOverWithoutCard() {
        screeningReturns(ScreeningType.REPAIR, ScreeningAnswer.YES);
        UserState user = newUser("STEP_6_FACEID");

        String reply = service.processMessage(user, "เคยเปลี่ยนบอร์ดครับ");

        assertThat(reply).contains("ประวัติการซ่อม");
        assertThat(user.getCurrentState()).isEqualTo("ADMIN_MODE");
        assertThat(user.getPreviousState()).isEqualTo("STEP_6_FACEID");
    }

    @Test
    void brokenFaceIdHandsOverWithoutCard() {
        screeningReturns(ScreeningType.FACE_ID, ScreeningAnswer.NO);
        UserState user = newUser("STEP_7_INSTALLMENT");

        String reply = service.processMessage(user, "สแกนไม่ได้ครับ");

        assertThat(reply).contains("สแกนหน้า");
        assertThat(user.getCurrentState()).isEqualTo("ADMIN_MODE");
    }

    @Test
    void deviceStillUnderInstallmentOrOtherIcloudHandsOverWithoutCard() {
        screeningReturns(ScreeningType.INSTALLMENT, ScreeningAnswer.YES);
        UserState user = newUser("STEP_8_DEVICE_PHOTOS");

        String reply = service.processMessage(user, "ติดผ่อนอยู่ครับ");

        assertThat(reply).contains("ติดผ่อน");
        assertThat(user.getCurrentState()).isEqualTo("ADMIN_MODE");
        verify(lineMessageService, never()).sendImages(anyString(), any()); // ไม่ขอรูปต่อ
    }

    @Test
    void unclearScreeningAnswerIsAskedAgainThenHandedOverOnSecondTry() {
        screeningReturns(ScreeningType.REPAIR, ScreeningAnswer.UNCLEAR);
        UserState user = newUser("STEP_6_FACEID");

        String reply = service.processMessage(user, "ไม่แน่ใจ");
        assertThat(reply).contains("ชัดเจน");
        assertThat(user.getCurrentState()).isEqualTo("STEP_6_FACEID");
        assertThat(user.getRetryCount()).isEqualTo(1);

        service.processMessage(user, "จำไม่ได้");
        assertThat(user.getCurrentState()).isEqualTo("ADMIN_MODE");
        assertThat(user.getRetryCount()).isZero();
    }

    // ══════════════════════════════════════════════════════════
    // ขั้นถามรุ่น
    // ══════════════════════════════════════════════════════════

    @Test
    void modelBelowIphone13IsRefusedAndStaysOnTheModelStep() {
        UserState user = newUser("STEP_2_CAPACITY");

        String reply = service.processMessage(user, "iPhone 12 Pro");

        assertThat(reply).isEqualTo(IphoneModelPolicy.UNSUPPORTED_BELOW_IPHONE_13_MESSAGE);
        assertThat(user.getCurrentState()).isEqualTo("STEP_2_CAPACITY");
    }

    @Test
    void modelIsReadFromTheRawMessageWhenAiFails() {
        UserState user = newUser("STEP_2_CAPACITY");

        service.processMessage(user, "14 พลัส");

        assertThat(user.getDeviceModel()).isEqualTo("14 Plus");
        assertThat(user.getCurrentState()).isEqualTo("STEP_3_PROVINCE");
    }

    @Test
    void iphoneDuoIsShownByItsRealName() {
        extractorReturns(new ExtractedData("18 Duo", 0, "unknown", "unknown"));
        UserState user = newUser("STEP_2_CAPACITY");

        String reply = service.processMessage(user, "ไอโฟนดูโอ");

        assertThat(user.getDeviceModel()).isEqualTo("Duo");
        assertThat(reply).contains("**iPhone Duo**");
    }

    @Test
    void unreadableModelTwiceHandsOverWithoutCard() {
        UserState user = newUser("STEP_2_CAPACITY");

        service.processMessage(user, "ไม่รู้สิ");
        assertThat(user.getCurrentState()).isEqualTo("STEP_2_CAPACITY");

        service.processMessage(user, "xyz");
        assertThat(user.getCurrentState()).isEqualTo("ADMIN_MODE");
        assertThat(user.getPreviousState()).isEqualTo("STEP_2_CAPACITY");
    }

    // ══════════════════════════════════════════════════════════
    // กรณีพิเศษ
    // ══════════════════════════════════════════════════════════

    @Test
    void panicWordPausesTheBotWithoutCard() {
        UserState user = newUser("STEP_4_AGE");

        String reply = service.processMessage(user, "ขอคุยกับคนหน่อย");

        assertThat(reply).contains("แอดมิน");
        assertThat(user.getCurrentState()).isEqualTo("ADMIN_MODE");
        assertThat(user.getPreviousState()).isEqualTo("STEP_4_AGE");
    }

    @Test
    void balloonOnlyStateLeftOverRestartsIcloudScreening() {
        // ข้อมูลเก่า: ลูกค้าเคยค้างสเต็ปท้ายของผ่อนบอลลูน แล้ว serviceName เปลี่ยนเป็นจำนำ iCloud
        UserState user = newUser("STEP_6_MONTH_SELECTION");

        String reply = service.processMessage(user, "12");

        assertThat(reply).contains("จำนำ iCloud").contains("รุ่นไหน");
        assertThat(user.getCurrentState()).isEqualTo("STEP_2_CAPACITY");
    }

    @Test
    void botStaysSilentWhileAdminIsHandling() {
        UserState user = newUser("ADMIN_MODE");

        assertThat(service.processMessage(user, "สวัสดีครับ")).isNull();
        assertThat(user.getCurrentState()).isEqualTo("ADMIN_MODE");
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
