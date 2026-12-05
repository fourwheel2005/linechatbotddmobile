package com.example.linechatbotddmobile.service.flow;

import com.example.linechatbotddmobile.dto.ExtractedData;
import com.example.linechatbotddmobile.entity.UserState;
import com.example.linechatbotddmobile.repository.UserStateRepository;
import com.example.linechatbotddmobile.service.ai.AiDataExtractorService;
import com.example.linechatbotddmobile.service.ai.AiScreeningService;
import com.example.linechatbotddmobile.service.line.LineMessageService;
import com.example.linechatbotddmobile.service.line.LineProfileService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.Mockito;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * Tests for {@link BalloonFlowService} focusing on safe, high-confidence assertions:
 *   - Service identity (supports / getServiceName)
 *   - Panic-keyword detection that escalates to ADMIN_MODE
 *   - First-touch transition from STEP_1_INFO to STEP_2_CAPACITY
 *   - Retry counter behavior under invalid input
 *
 * Heavy AI-dependent state transitions are out of scope here — they belong in a
 * separate integration test with WireMock for the OpenAI endpoint.
 */
class BalloonFlowServiceTests {

    private UserStateRepository userStateRepository;
    private LineMessageService lineMessageService;
    private AiDataExtractorService aiDataExtractorService;
    private AiScreeningService aiScreeningService;
    private LineProfileService lineProfileService;
    private BalloonFlowService service;

    @BeforeEach
    void setUp() {
        userStateRepository = Mockito.mock(UserStateRepository.class);
        lineMessageService = Mockito.mock(LineMessageService.class);
        aiDataExtractorService = Mockito.mock(AiDataExtractorService.class);
        aiScreeningService = Mockito.mock(AiScreeningService.class);
        lineProfileService = Mockito.mock(LineProfileService.class);
        when(lineProfileService.getDisplayName(anyString())).thenReturn("ลูกค้าทดสอบ");

        service = new BalloonFlowService(
                userStateRepository,
                lineMessageService,
                aiDataExtractorService,
                aiScreeningService,
                lineProfileService,
                com.example.linechatbotddmobile.config.BotProfile.legacy()
        );
    }

    @Test
    void supportsOnlyBalloonService() {
        assertThat(service.supports("ผ่อนบอลลูน")).isTrue();
        assertThat(service.supports("ผ่อนบัตร")).isFalse();
        assertThat(service.supports("")).isFalse();
        assertThat(service.supports(null)).isFalse();
    }

    @Test
    void serviceNameIsStable() {
        // ห้ามเปลี่ยน — ใช้เป็นคีย์ภายนอกอ้างอิงในระบบ admin card
        assertThat(service.getServiceName()).isEqualTo("ผ่อนบอลลูน");
    }

    @Test
    void step1InfoTransitionsToStep2Capacity() {
        UserState user = newUser("U-1", "STEP_1_INFO");

        String reply = service.processMessage(user, "สวัสดีครับ");

        assertThat(user.getCurrentState()).isEqualTo("STEP_2_CAPACITY");
        assertThat(reply).contains("รุ่นไหน");
        // ขั้นนี้ไม่ต้องคุย AI / DB อะไรเพิ่ม
        verify(aiDataExtractorService, never()).extractInfo(anyString(), any());
    }

    @Test
    void greetingUsesTheBotNameOfEachOa() {
        String shop = service.processMessage(newUser("U-1", "STEP_1_INFO"), "สวัสดีครับ");
        assertThat(shop).contains("น้องทันใจยินดีให้บริการ").doesNotContain("น้องดีดี");

        BalloonFlowService exchange = new BalloonFlowService(userStateRepository, lineMessageService, aiDataExtractorService,
                aiScreeningService, lineProfileService,
                com.example.linechatbotddmobile.config.BotProfile.of("exchange", "Cex", "", ""));
        String ex = exchange.processMessage(newUser("U-2", "STEP_1_INFO"), "สวัสดีครับ");
        assertThat(ex).contains("น้องดีดียินดีให้บริการ").doesNotContain("น้องทันใจ");
    }

    @Test
    void shopOaKeepsItsOriginalGuideImages() {
        when(aiScreeningService.interpret(any(), anyString())).thenReturn(AiScreeningService.ScreeningAnswer.NO);
        service.processMessage(newUser("U-img", "STEP_8_DEVICE_PHOTOS"), "ไม่ติดผ่อนครับ");
        verify(lineMessageService).sendImages("U-img", java.util.List.of(
                "https://cdn.jsdelivr.net/gh/fourwheel2005/image@main/checkiphone.jpg",
                "https://cdn.jsdelivr.net/gh/fourwheel2005/image@main/mirror-photo-guide.jpg"));

        service.processMessage(newUser("U-img", "STEP_9_APPROVED_PHOTO"), "");
        verify(lineMessageService).sendImage("U-img", "https://cdn.jsdelivr.net/gh/fourwheel2005/image@main/S__11976713.jpg");
    }

    @Test
    void exchangeOaSendsItsOwnGuideImages() {
        BalloonFlowService exchange = new BalloonFlowService(userStateRepository, lineMessageService, aiDataExtractorService,
                aiScreeningService, lineProfileService,
                com.example.linechatbotddmobile.config.BotProfile.of("exchange", "Cex", "", ""));
        when(aiScreeningService.interpret(any(), anyString())).thenReturn(AiScreeningService.ScreeningAnswer.NO);

        UserState user = newUser("U-ex", "STEP_8_DEVICE_PHOTOS");
        exchange.processMessage(user, "ไม่ติดผ่อนครับ");
        assertThat(user.getCurrentState()).isEqualTo("STEP_9_SETTINGS_PHOTO");
        verify(lineMessageService).sendImages("U-ex", java.util.List.of(
                "https://cdn.jsdelivr.net/gh/fourwheel2005/image@main/exchange/device-photo-7-angles.jpg",
                "https://cdn.jsdelivr.net/gh/fourwheel2005/image@main/exchange/mirror-photo-guide.jpg"));

        exchange.processMessage(newUser("U-ex", "STEP_9_APPROVED_PHOTO"), "");
        verify(lineMessageService).sendImage("U-ex",
                "https://cdn.jsdelivr.net/gh/fourwheel2005/image@main/exchange/spec-screenshot-guide.jpg");
    }

    @Test
    void photoCountIsFourToFiveForTheShopAndSevenForExchange() {
        BalloonFlowService exchange = new BalloonFlowService(userStateRepository, lineMessageService, aiDataExtractorService,
                aiScreeningService, lineProfileService,
                com.example.linechatbotddmobile.config.BotProfile.of("exchange", "Cex", "", ""));
        when(aiScreeningService.interpret(any(), anyString())).thenReturn(AiScreeningService.ScreeningAnswer.NO);

        // ขอรูป
        assertThat(service.processMessage(newUser("U-s", "STEP_8_DEVICE_PHOTOS"), "ไม่ติดผ่อน"))
                .contains("ถ่ายรูปรอบเครื่อง 4-5 รูป");
        assertThat(exchange.processMessage(newUser("U-e", "STEP_8_DEVICE_PHOTOS"), "ไม่ติดผ่อน"))
                .contains("ถ่ายรูปรอบเครื่อง 7 รูป").doesNotContain("4-5");

        // ได้รับรูปทีละรูป
        assertThat(service.processMessage(newUser("U-s", "STEP_9_SETTINGS_PHOTO"), "[รูปภาพ]"))
                .contains("ทยอยส่งมาให้ครบ 4-5 รูป");
        assertThat(exchange.processMessage(newUser("U-e", "STEP_9_SETTINGS_PHOTO"), "[รูปภาพ]"))
                .contains("ทยอยส่งมาให้ครบ 7 รูป").doesNotContain("4-5");

        // การ์ดให้แอดมินตรวจรูป
        UserState shopUser = newUser("U-s", "STEP_9_SETTINGS_PHOTO");
        service.processMessage(shopUser, "ครบแล้ว");
        UserState exUser = newUser("U-e", "STEP_9_SETTINGS_PHOTO");
        exchange.processMessage(exUser, "ครบแล้ว");
        verify(lineMessageService).sendAdminApprovalCard(any(), any(), any(), any(), org.mockito.ArgumentMatchers.eq("U-s"),
                org.mockito.ArgumentMatchers.contains("ตรวจรูปรอบเครื่อง 4-5 รูป"));
        verify(lineMessageService).sendAdminApprovalCard(org.mockito.ArgumentMatchers.eq("Cex"), any(), any(), any(),
                org.mockito.ArgumentMatchers.eq("U-e"), org.mockito.ArgumentMatchers.contains("ตรวจรูปรอบเครื่อง 7 รูป"));
    }

    @Test
    void panicKeywordEscalatesToAdminMode() {
        UserState user = newUser("U-panic", "STEP_2_CAPACITY");

        String reply = service.processMessage(user, "คุยกับคน");

        assertThat(user.getCurrentState()).isEqualTo("ADMIN_MODE");
        assertThat(user.getPreviousState()).isEqualTo("STEP_2_CAPACITY");
        verify(userStateRepository, times(1)).save(user);
        verify(lineMessageService, times(1))
                .sendEmergencyCard(anyString(), anyString(), anyString(), anyString(), anyString(), anyString());
        assertThat(reply).isNotBlank();
    }

    @Test
    void invalidIphoneModelIncrementsRetryButKeepsStep() {
        when(aiDataExtractorService.extractInfo(anyString(), any()))
                .thenReturn(new ExtractedData("unknown", 0, "unknown", "unknown"));

        UserState user = newUser("U-retry", "STEP_2_CAPACITY");
        user.setRetryCount(0);

        String reply = service.processMessage(user, "ไม่รู้สิ บอกไม่ถูก xyz");

        assertThat(user.getCurrentState()).isEqualTo("STEP_2_CAPACITY");
        assertThat(user.getRetryCount()).isEqualTo(1);
        assertThat(reply).isNotBlank();
    }

    @Test
    void modelIsGuessedFromRawMessageWhenAiExtractionFails() {
        // AI ล่ม/ตอบ unknown → ต้องเดารุ่นจากข้อความให้ครบทั้งรุ่นย่อย ไม่ใช่เหลือแต่เลขรุ่น
        // (ถ้าเหลือแค่ "13" ลูกค้าจะโดนเสนอราคา 4,000 แทน 6,000)
        when(aiDataExtractorService.extractInfo(anyString(), any()))
                .thenReturn(new ExtractedData("unknown", 0, "unknown", "unknown"));

        assertThat(modelFor("13 Pro Max")).isEqualTo("13 Pro Max");
        assertThat(modelFor("14 Plus")).isEqualTo("14 Plus");
        assertThat(modelFor("13 Mini")).isEqualTo("13 mini");
        assertThat(modelFor("17 Air")).isEqualTo("17 Air");
        assertThat(modelFor("16E")).isEqualTo("16e");
        assertThat(modelFor("15 PRO")).isEqualTo("15 Pro");
        assertThat(modelFor("16")).isEqualTo("16");
        // iPhone 18
        assertThat(modelFor("18")).isEqualTo("18");
        assertThat(modelFor("18 Pro")).isEqualTo("18 Pro");
        assertThat(modelFor("18 pm")).isEqualTo("18 Pro Max");
    }

    // ══════════════════════════════════════════════════════════
    // iPhone Duo — ชื่อรุ่นจริงไม่มีตัวเลข ต้องเก็บเป็น "Duo" ชื่อเดียวเสมอ
    // ══════════════════════════════════════════════════════════

    @Test
    void iphoneDuoIsRecognisedWithoutAModelNumberWhenAiFails() {
        aiReturnsModel("unknown");

        assertThat(modelFor("Duo")).isEqualTo("Duo");
        assertThat(modelFor("iPhone Duo")).isEqualTo("Duo");
        assertThat(modelFor("iphoneduo")).isEqualTo("Duo");
        assertThat(modelFor("ไอโฟนดูโอ")).isEqualTo("Duo");
        assertThat(modelFor("ดูโอ ครับ")).isEqualTo("Duo");
        assertThat(modelFor("18 Duo")).isEqualTo("Duo");   // ชื่อเก่าที่ลูกค้าอาจพิมพ์ ต้องรวมเป็นชื่อเดียว
    }

    @Test
    void iphoneDuoIsCanonicalisedWhateverTheAiReturns() {
        aiReturnsModel("18 Duo");                           // AI เลียนตัวอย่างเก่า
        assertThat(modelFor("iPhone Duo")).isEqualTo("Duo");

        aiReturnsModel("ดูโอ");                             // AI ส่งคำไทยกลับมา
        assertThat(modelFor("ไอโฟนดูโอ")).isEqualTo("Duo");

        aiReturnsModel("18");                               // AI ตัดคำว่า Duo ทิ้ง → ห้ามเสนอราคา iPhone 18
        assertThat(modelFor("iPhone 18 Duo")).isEqualTo("Duo");
    }

    @Test
    void iphoneDuoConfirmationKeepsTheExistingSentence() {
        aiReturnsModel("Duo");
        UserState user = newUser("U-duo", "STEP_2_CAPACITY");

        String reply = service.processMessage(user, "iPhone Duo");

        assertThat(reply).isEqualTo("รับทราบครับ รุ่น **iPhone Duo** นะครับ! 📱\n"
                + "👉 ความจุ **กี่ GB** ครับผม? (เช่น 128, 256, 512)");
        assertThat(user.getCurrentState()).isEqualTo("STEP_3_PROVINCE");
    }

    // ══════════════════════════════════════════════════════════
    // ชื่อรุ่นย่อยภาษาไทย + กัน AI ตัดรุ่นย่อยทิ้ง (เสี่ยงเสนอราคาต่ำกว่าจริง)
    // ══════════════════════════════════════════════════════════

    @Test
    void thaiSubModelWordsAreUnderstoodWhenAiFails() {
        aiReturnsModel("unknown");

        assertThat(modelFor("14 พลัส")).isEqualTo("14 Plus");
        assertThat(modelFor("13 โปรแม็กซ์")).isEqualTo("13 Pro Max");
        assertThat(modelFor("13 โปรแมก")).isEqualTo("13 Pro Max");
        assertThat(modelFor("15 โปร")).isEqualTo("15 Pro");
        assertThat(modelFor("13 มินิ")).isEqualTo("13 mini");
        assertThat(modelFor("17 แอร์")).isEqualTo("17 Air");
        assertThat(modelFor("ไอโฟน 14 plus")).isEqualTo("14 Plus");  // มีคำว่าไอโฟนนำหน้า
    }

    @Test
    void subModelTypedRightAfterTheNumberWinsOverABareNumberFromAi() {
        aiReturnsModel("14");
        assertThat(modelFor("14 พลัส")).isEqualTo("14 Plus");

        aiReturnsModel("15");
        assertThat(modelFor("15 Pro ครับ")).isEqualTo("15 Pro");

        aiReturnsModel("13");
        assertThat(modelFor("13pm")).isEqualTo("13 Pro Max");
    }

    @Test
    void aiAnswerIsKeptWhenTheMessageHasNoExplicitSubModel() {
        aiReturnsModel("15");
        assertThat(modelFor("15 มีโปรโมชั่นไหมครับ")).isEqualTo("15");   // "โปรโมชั่น" ไม่ใช่รุ่น Pro
        assertThat(modelFor("15 promotion")).isEqualTo("15");

        aiReturnsModel("16");
        assertThat(modelFor("16 ครับ")).isEqualTo("16");

        aiReturnsModel("15 Pro");                           // AI ตอบรุ่นย่อยมาแล้ว → เชื่อ AI ไม่ทับ
        assertThat(modelFor("15 pm")).isEqualTo("15 Pro");
    }

    private void aiReturnsModel(String model) {
        when(aiDataExtractorService.extractInfo(anyString(), any()))
                .thenReturn(new ExtractedData(model, 0, "unknown", "unknown"));
    }

    private String modelFor(String customerMessage) {
        UserState user = newUser("U-guess", "STEP_2_CAPACITY");
        service.processMessage(user, customerMessage);
        return user.getDeviceModel();
    }

    @Test
    void secondInvalidIphoneModelEscalatesToAdminMode() {
        when(aiDataExtractorService.extractInfo(anyString(), any()))
                .thenReturn(new ExtractedData("unknown", 0, "unknown", "unknown"));

        UserState user = newUser("U-retry2", "STEP_2_CAPACITY");
        user.setRetryCount(1); // ครั้งที่ 2

        String reply = service.processMessage(user, "ก็บอกแล้วไง");

        // ครั้งที่ 2 → MAX_RETRY_ATTEMPTS=2 → ADMIN_MODE
        assertThat(user.getCurrentState()).isEqualTo("ADMIN_MODE");
        assertThat(user.getRetryCount()).isZero();
        assertThat(reply).isNotBlank();
    }

    // ══════════════════════════════════════════════════════════
    // เลือกจำนวนเดือน → สรุปยอดให้ลูกค้า แล้วส่งการ์ดปุ่มให้แอดมินทำรายการต่อ
    // ══════════════════════════════════════════════════════════

    @Test
    void choosingMonthsSendsTheCustomerAFullSummaryThenTheAdminCard() {
        UserState user = newUser("U-sum", "STEP_6_MONTH_SELECTION");
        user.setDeviceModel("15");
        user.setCapacity("128GB");
        user.setFullName("กษิดิศ ทรงศิลป์");

        String reply = service.processMessage(user, "8 เดือน");

        // iPhone 15: รับซื้อ 8,000 / 8 เดือน งวดละ 2,190 → หักงวดแรก ได้รับ 5,810
        assertThat(reply).isEqualTo("ลูกค้ารับยอด 8,000 บาท ชำระ 8 เดือน\n\n"
                + "ตรงนี้งวดแรกจะถูกหัก 2,190 นะครับ \n\n"
                + "ยอดที่ได้รับ 5,810 นะครับ\n\n"
                + "งวดถัดไป        " + BalloonFlowService.nextInstallmentDate(java.time.LocalDate.now(java.time.ZoneId.of("Asia/Bangkok"))) + "\n\n"
                + "🙇🏻 ลูกค้ารับยอดนี้ไหมครับ 🙏🏻💛");
        assertThat(user.getCurrentState()).isEqualTo("ADMIN_MODE");

        verify(lineMessageService).sendSuccessCard(
                com.example.linechatbotddmobile.config.AdminGroup.MAIN_GROUP_ID,
                "ผ่อนบอลลูน", "balloon", "ลูกค้าทดสอบ", "U-sum",
                "ชื่อ: กษิดิศ ทรงศิลป์\n"
                        + "รุ่น: iPhone 15 128GB\n"
                        + "ยอดรับซื้อ: 8,000 บ.\n"
                        + "ผ่อน 8 เดือน งวดละ 2,190 บ.\n"
                        + "รวมผ่อนทั้งหมด: 17,520 บ.\n"
                        + "(บอทส่งสรุปยอดให้ลูกค้าแล้ว)");
    }

    @Test
    void summaryUsesTheRealDuoNameAndOmitsMissingName() {
        UserState user = newUser("U-duo-sum", "STEP_6_MONTH_SELECTION");
        user.setDeviceModel("18 Duo");
        user.setCapacity("256GB");

        String reply = service.processMessage(user, "15");

        // iPhone Duo: รับซื้อ 21,000 / 15 เดือน งวดละ 3,490 → ได้รับ 17,510
        assertThat(reply).startsWith("ลูกค้ารับยอด 21,000 บาท ชำระ 15 เดือน\n\n")
                .contains("ตรงนี้งวดแรกจะถูกหัก 3,490 นะครับ")
                .contains("ยอดที่ได้รับ 17,510 นะครับ");
        verify(lineMessageService).sendSuccessCard(anyString(), anyString(), anyString(), anyString(), anyString(),
                org.mockito.ArgumentMatchers.startsWith("รุ่น: iPhone Duo 256GB\n"));
    }

    @Test
    void summaryFollowsTheShopPatternExactly() {
        assertThat(BalloonFlowService.customerSummary(10_000, 6, 1_460, java.time.LocalDate.of(2026, 12, 5)))
                .isEqualTo("ลูกค้ารับยอด 10,000 บาท ชำระ 6 เดือน\n\n"
                        + "ตรงนี้งวดแรกจะถูกหัก 1,460 นะครับ \n\n"
                        + "ยอดที่ได้รับ 8,540 นะครับ\n\n"
                        + "งวดถัดไป        5 มกราคม 70\n\n"
                        + "🙇🏻 ลูกค้ารับยอดนี้ไหมครับ 🙏🏻💛");
    }

    @Test
    void nextInstallmentDateIsTheSameDayNextMonthInThai() {
        assertThat(BalloonFlowService.nextInstallmentDate(java.time.LocalDate.of(2026, 12, 5))).isEqualTo("5 มกราคม 70");
        assertThat(BalloonFlowService.nextInstallmentDate(java.time.LocalDate.of(2026, 12, 31))).isEqualTo("31 มกราคม 70");
        assertThat(BalloonFlowService.nextInstallmentDate(java.time.LocalDate.of(2027, 1, 20))).isEqualTo("20 กุมภาพันธ์ 70");
        // เดือนถัดไปไม่มีวันนั้น → วันสุดท้ายของเดือน
        assertThat(BalloonFlowService.nextInstallmentDate(java.time.LocalDate.of(2027, 1, 31))).isEqualTo("28 กุมภาพันธ์ 70");
        assertThat(BalloonFlowService.nextInstallmentDate(java.time.LocalDate.of(2028, 1, 30))).isEqualTo("29 กุมภาพันธ์ 71"); // ปีอธิกสุรทิน
        assertThat(BalloonFlowService.nextInstallmentDate(java.time.LocalDate.of(2027, 3, 31))).isEqualTo("30 เมษายน 70");
        assertThat(BalloonFlowService.nextInstallmentDate(java.time.LocalDate.of(2027, 5, 1))).isEqualTo("1 มิถุนายน 70");
        assertThat(BalloonFlowService.nextInstallmentDate(java.time.LocalDate.of(2027, 11, 30))).isEqualTo("30 ธันวาคม 70");
        assertThat(BalloonFlowService.nextInstallmentDate(java.time.LocalDate.of(2056, 12, 1))).isEqualTo("1 มกราคม 00");
    }

    @Test
    void exchangeOaUsesTheSameSummaryPattern() {
        BalloonFlowService exchange = new BalloonFlowService(userStateRepository, lineMessageService, aiDataExtractorService,
                aiScreeningService, lineProfileService,
                com.example.linechatbotddmobile.config.BotProfile.of("exchange", "Cex", "", ""));
        UserState user = newUser("U-ex-sum", "STEP_6_MONTH_SELECTION");
        user.setDeviceModel("15");
        user.setCapacity("128GB");

        assertThat(exchange.processMessage(user, "8")).startsWith("ลูกค้ารับยอด 8,000 บาท ชำระ 8 เดือน\n\n")
                .contains("ยอดที่ได้รับ 5,810 นะครับ").endsWith("🙇🏻 ลูกค้ารับยอดนี้ไหมครับ 🙏🏻💛");
        verify(lineMessageService).sendSuccessCard(org.mockito.ArgumentMatchers.eq("Cex"), anyString(), anyString(), anyString(),
                org.mockito.ArgumentMatchers.eq("U-ex-sum"), anyString());
    }

    @Test
    void invalidMonthChoiceAsksAgainWithoutSummaryOrCard() {
        UserState user = newUser("U-bad-month", "STEP_6_MONTH_SELECTION");
        user.setDeviceModel("13 mini"); // มีแค่ 6, 8, 10, 12

        String reply = service.processMessage(user, "15");

        assertThat(reply).contains("6, 8, 10 หรือ 12").doesNotContain("ลูกค้ารับยอด");
        assertThat(user.getCurrentState()).isEqualTo("STEP_6_MONTH_SELECTION");
        verify(lineMessageService, never()).sendSuccessCard(anyString(), anyString(), anyString(), anyString(), anyString(), anyString());
    }

    // --- helpers ---
    private static UserState newUser(String userId, String state) {
        UserState u = new UserState();
        u.setLineUserId(userId);
        u.setCurrentState(state);
        u.setRetryCount(0);
        return u;
    }
}
