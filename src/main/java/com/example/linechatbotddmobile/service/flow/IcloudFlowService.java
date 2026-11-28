package com.example.linechatbotddmobile.service.flow;

import com.example.linechatbotddmobile.dto.ExtractedData;
import com.example.linechatbotddmobile.entity.UserState;
import com.example.linechatbotddmobile.repository.UserStateRepository;
import com.example.linechatbotddmobile.service.ai.AiDataExtractorService;
import com.example.linechatbotddmobile.service.ai.AiScreeningService;
import com.example.linechatbotddmobile.service.ai.AiScreeningService.ScreeningAnswer;
import com.example.linechatbotddmobile.service.line.LineMessageService;
import com.example.linechatbotddmobile.util.IphoneModelPolicy;
import com.example.linechatbotddmobile.util.IphoneModelResolver;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

import java.time.LocalDateTime;
import java.time.LocalTime;
import java.time.ZoneId;
import java.util.List;

/**
 * 🔒 flow คัดกรองลูกค้า "จำนำ iCloud"
 *
 * ถามคำถามคัดกรองชุดเดียวกับผ่อนบอลลูน (รุ่น → ความจุ → จังหวัด → อายุ → ประวัติซ่อม → Face ID
 * → ติดผ่อน/ติด iCloud ร้านอื่น → รูปรอบเครื่อง) แล้ว "จบที่รูปรอบเครื่อง"
 *
 * ⚠️ ตามที่ร้านกำหนด: flow นี้ "ไม่ส่งการ์ดแจ้งเตือนเข้ากลุ่มแอดมินเลย" ทุกกรณี
 *    (คัดกรองผ่านครบ / ไม่ผ่านเกณฑ์ / ตอบไม่ชัดเกินกำหนด) — แอดมินเข้ามาดูแชทและจัดการต่อเอง
 *    ทุกทางออกของ flow จะพักบอทไว้ที่ ADMIN_MODE (บอทเงียบ) เพื่อไม่ให้บอทตอบทับตอนแอดมินคุย
 *
 * ชื่อ state ใช้ชุดเดียวกับผ่อนบอลลูน (STEP_1_INFO … STEP_9_SETTINGS_PHOTO) โดยมี serviceName
 * เป็นตัวแยกว่าเป็น flow ไหน — ระบบส่วนกลางที่อิง state (ตัวเตือนลูกค้าเงียบ, ปุ่มคืนบอท,
 * การเช็คว่ากำลังคุยค้างกลาง flow) จึงทำงานกับ flow นี้ได้ทันทีโดยไม่ต้องแก้
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class IcloudFlowService implements ServiceFlowHandler {

    public static final String SERVICE_NAME = "จำนำ iCloud";

    private static final ZoneId BANGKOK_ZONE = ZoneId.of("Asia/Bangkok");
    private static final int MAX_RETRY_ATTEMPTS = 2;
    private static final int MIN_AGE = 18;
    private static final int MAX_AGE = 55;
    private static final LocalTime SHOP_OPEN_TIME = LocalTime.of(8, 30);
    private static final LocalTime SHOP_CLOSE_TIME = LocalTime.of(19, 0);

    static final String ADMIN_MODE = "ADMIN_MODE";
    static final String PHOTO_STATE = "STEP_9_SETTINGS_PHOTO";

    // 📸 รูปตัวอย่างการถ่ายรอบเครื่อง + 🪞 คู่มือถ่ายหน้ากระจก — ชุดเดียวกับผ่อนบอลลูน (เสิร์ฟผ่าน jsDelivr)
    static final String DEVICE_PHOTO_EXAMPLE_IMAGE_URL =
            "https://cdn.jsdelivr.net/gh/fourwheel2005/image@main/checkiphone.jpg";
    static final String MIRROR_PHOTO_GUIDE_IMAGE_URL =
            "https://cdn.jsdelivr.net/gh/fourwheel2005/image@main/mirror-photo-guide.jpg";

    private final UserStateRepository userStateRepository;
    private final LineMessageService lineMessageService;
    private final AiDataExtractorService aiDataExtractorService;
    private final AiScreeningService aiScreeningService;

    @Override
    public boolean supports(String serviceName) {
        return SERVICE_NAME.equals(serviceName);
    }

    @Override
    public String getServiceName() {
        return SERVICE_NAME;
    }

    @Override
    public String processMessage(UserState userState, String userMessage) {
        String state = userState.getCurrentState() != null ? userState.getCurrentState() : "STEP_1_INFO";
        String msg = userMessage.trim();
        String lastMessage = userState.getLastUserMessage();

        // ปกติข้อความกลุ่มนี้ถูก panic mode ของ LineWebhookController ดักไปก่อนแล้ว
        // ตรงนี้เป็นตาข่ายสำรอง (เช่นข้อความที่มาจากพิกัด Location) — พักบอทเฉยๆ ไม่ส่งการ์ด
        boolean isPanic = msg.matches(".*(แอดมิน|คุยกับคน|อ่านดีๆ|บอกไปแล้ว|บอท|ไม่รู้เรื่อง|อะไรเนี่ย).*");
        if (isPanic && !ADMIN_MODE.equals(state)) {
            String reply = handOverToAdmin(userState,
                    "รับทราบครับ น้องทันใจขออภัยในความไม่สะดวกนะครับ 🙏 เดี๋ยวแอดมินเข้ามาดูแลเคสนี้ให้นะครับ");
            return saveAndReturn(userState, msg, reply);
        }

        String responseMessage;

        switch (state) {

            // ══════════════════════════════════════════════════════════
            case "STEP_1_INFO": // เริ่มต้น → ถามรุ่น
                // ══════════════════════════════════════════════════════════
                responseMessage = greetAndAskModel(userState);
                break;

            // ══════════════════════════════════════════════════════════
            case "STEP_2_CAPACITY": // รับรุ่น → ถามความจุ
                // ══════════════════════════════════════════════════════════
                if (IphoneModelPolicy.isUnsupportedBelowIphone13Message(msg)) {
                    userState.setRetryCount(0);
                    responseMessage = IphoneModelPolicy.UNSUPPORTED_BELOW_IPHONE_13_MESSAGE;
                    break;
                }

                ExtractedData modelData = aiDataExtractorService.extractInfo(msg, lastMessage);
                String extractedModel = IphoneModelResolver.resolve(modelData.deviceModel(), msg);

                if (extractedModel == null || "unknown".equalsIgnoreCase(extractedModel)) {
                    responseMessage = handleRetryLogic(userState,
                            "น้องทันใจยังไม่ทราบรุ่นเลยครับ 😅 รบกวนแจ้ง 'รุ่นไอโฟน' เช่น 13 Pro Max หรือ 15 Pro อีกครั้งนะครับ 📱");
                    break;
                }

                if (IphoneModelPolicy.isUnsupportedBelowIphone13Model(extractedModel)) {
                    userState.setRetryCount(0);
                    responseMessage = IphoneModelPolicy.UNSUPPORTED_BELOW_IPHONE_13_MESSAGE;
                    break;
                }

                userState.setRetryCount(0);
                userState.setDeviceModel(extractedModel);
                userState.setCurrentState("STEP_3_PROVINCE");
                responseMessage = "รับทราบครับ รุ่น **iPhone " + IphoneModelResolver.displayName(extractedModel) + "** นะครับ! 📱\n" +
                        "👉 ความจุ **กี่ GB** ครับผม? (เช่น 128, 256, 512)";
                break;

            // ══════════════════════════════════════════════════════════
            case "STEP_3_PROVINCE": // รับความจุ → ถามจังหวัด
                // ══════════════════════════════════════════════════════════
                String extractedCapacity = aiDataExtractorService.extractInfo(msg, lastMessage).capacity();

                if (isUnknown(extractedCapacity)) {
                    responseMessage = handleRetryLogic(userState,
                            "รบกวนระบุความจุอีกครั้งนะครับ 🙏 เช่น 128GB, 256GB ครับ");
                    break;
                }

                userState.setRetryCount(0);
                userState.setCapacity(extractedCapacity);
                userState.setCurrentState("STEP_4_AGE");
                responseMessage = "ความจุ **" + extractedCapacity + "** นะครับ! ✨\n" +
                        "👉 ลูกค้าอยู่ **จังหวัด** อะไรครับ?";
                break;

            // ══════════════════════════════════════════════════════════
            case "STEP_4_AGE": // รับจังหวัด → ถามอายุ
                // ══════════════════════════════════════════════════════════
                String extractedProvince = aiDataExtractorService.extractInfo(msg, lastMessage).province();

                if (isUnknown(extractedProvince)) {
                    responseMessage = handleRetryLogic(userState,
                            "รบกวนแจ้งจังหวัดที่ลูกค้าอยู่ให้น้องทันใจอีกครั้งนะครับ 📍 (เช่น ชลบุรี, กรุงเทพ)");
                    break;
                }

                userState.setRetryCount(0);
                userState.setProvince(extractedProvince);
                userState.setCurrentState("STEP_5_REPAIR");
                responseMessage = "จังหวัด " + extractedProvince + " รับทราบครับ 📍\n" +
                        "👉 แล้วลูกค้า **อายุ** เท่าไหร่ครับ?";
                break;

            // ══════════════════════════════════════════════════════════
            case "STEP_5_REPAIR": // รับอายุ → เช็คเกณฑ์ → ถามประวัติซ่อม
                // ══════════════════════════════════════════════════════════
                Integer extractedAge = extractAge(msg, lastMessage);

                if (extractedAge == null || extractedAge == 0) {
                    responseMessage = handleRetryLogic(userState,
                            "รบกวนระบุตัวเลขอายุให้น้องทันใจหน่อยนะครับ (เช่น 25)");
                    break;
                }

                if (extractedAge < MIN_AGE || extractedAge > MAX_AGE) {
                    responseMessage = handOverToAdmin(userState,
                            "ขอบคุณที่แจ้งนะครับ 🙏 เกณฑ์อายุที่กำหนดอยู่ที่ **18 - 55 ปี** เดี๋ยวแอดมินเข้ามาดูแลต่อให้นะครับ");
                    break;
                }

                userState.setRetryCount(0);
                userState.setCurrentState("STEP_6_FACEID");
                responseMessage = "อายุ " + extractedAge + " ปี รับทราบครับ 👍\n\n" +
                        "ถัดไปน้องทันใจขอเช็คประวัติเครื่องหน่อยครับ 🔍\n" +
                        "👉 เครื่องเคยแกะซ่อม หรือเปลี่ยนชิ้นส่วนใดๆ มาไหมครับ?";
                break;

            // ══════════════════════════════════════════════════════════
            case "STEP_6_FACEID": // ตรวจประวัติซ่อม → ถาม Face ID
                // ══════════════════════════════════════════════════════════
                ScreeningAnswer repairAns = aiScreeningService.interpret(AiScreeningService.ScreeningType.REPAIR, msg);
                if (repairAns == ScreeningAnswer.YES) {
                    responseMessage = handOverToAdmin(userState,
                            "ขอบคุณสำหรับข้อมูลนะครับ 🙏 เรื่องประวัติการซ่อม เดี๋ยวแอดมินเข้ามาตรวจสอบให้นะครับ");
                    break;
                }
                if (repairAns == ScreeningAnswer.UNCLEAR) {
                    responseMessage = handleRetryLogic(userState,
                            "รบกวนตอบให้น้องทันใจชัดเจนอีกนิดครับ เช่น 'ไม่เคยแกะเลยครับ' หรือ 'เคยเปลี่ยนแบตครับ'");
                    break;
                }

                userState.setRetryCount(0);
                userState.setCurrentState("STEP_7_INSTALLMENT");
                responseMessage = "โอเคครับ 👍 แล้ว **Face ID (สแกนหน้า)** ใช้งานได้ปกติไหมครับ?";
                break;

            // ══════════════════════════════════════════════════════════
            case "STEP_7_INSTALLMENT": // ตรวจ Face ID → ถามติดผ่อน/ติด iCloud ร้านอื่น
                // ══════════════════════════════════════════════════════════
                ScreeningAnswer faceIdAns = aiScreeningService.interpret(AiScreeningService.ScreeningType.FACE_ID, msg);
                if (faceIdAns == ScreeningAnswer.NO) {
                    responseMessage = handOverToAdmin(userState,
                            "รับทราบครับ 🙏 เรื่องการสแกนหน้า เดี๋ยวแอดมินเข้ามาตรวจสอบให้นะครับ");
                    break;
                }
                if (faceIdAns == ScreeningAnswer.UNCLEAR) {
                    responseMessage = handleRetryLogic(userState,
                            "รบกวนตอบให้น้องทันใจทราบชัดๆ นิดนึงครับ เช่น 'ปกติครับ' หรือ 'สแกนไม่ได้ค่ะ'");
                    break;
                }

                userState.setRetryCount(0);
                userState.setCurrentState("STEP_8_DEVICE_PHOTOS");
                responseMessage = "เยี่ยมเลยครับ 😊 แล้วเครื่องมี **ติดผ่อนกับร้านอื่น หรือติดใส่ iCloud ร้านอื่น** ไหมครับ?";
                break;

            // ══════════════════════════════════════════════════════════
            case "STEP_8_DEVICE_PHOTOS": // ตรวจติดผ่อน → ขอรูปรอบเครื่อง
                // ══════════════════════════════════════════════════════════
                ScreeningAnswer installAns = aiScreeningService.interpret(AiScreeningService.ScreeningType.INSTALLMENT, msg);
                if (installAns == ScreeningAnswer.YES) {
                    responseMessage = handOverToAdmin(userState,
                            "ขอบคุณสำหรับข้อมูลครับ 🙏 เรื่องการติดผ่อน/ติด iCloud ร้านอื่น เดี๋ยวแอดมินเข้ามาตรวจสอบให้นะครับ");
                    break;
                }
                if (installAns == ScreeningAnswer.UNCLEAR) {
                    responseMessage = handleRetryLogic(userState,
                            "รบกวนยืนยันใหม่อีกครั้งครับ เช่น 'ไม่ติดผ่อนครับ' หรือ 'เครื่องเปล่าครับ'");
                    break;
                }

                userState.setRetryCount(0);
                userState.setCurrentState(PHOTO_STATE);
                lineMessageService.sendImages(userState.getLineUserId(), List.of(
                        DEVICE_PHOTO_EXAMPLE_IMAGE_URL,
                        MIRROR_PHOTO_GUIDE_IMAGE_URL
                ));
                responseMessage = "ผ่านการตรวจสอบเบื้องต้นเรียบร้อยครับ 🎉✅\n\n" +
                        "เพื่อให้แอดมินประเมินสภาพภายนอกได้ชัดเจน รบกวนลูกค้า:\n" +
                        "📸 **ถ่ายรูปรอบเครื่อง 4-5 รูป** (หน้า-หลัง-ข้าง)\n" +
                        "ส่งมาให้น้องทันใจดูสภาพหน่อยครับ\n" +
                        "🪞 ลูกค้าที่มีมือถือเครื่องเดียว ถ่ายผ่านกระจกเงาได้เลยครับ (ดูวิธีตามรูปคู่มือที่แนบให้ด้านบนได้เลยครับ)✨";
                break;

            // ══════════════════════════════════════════════════════════
            case PHOTO_STATE: // รับรูปรอบเครื่อง → จบการคัดกรอง (ไม่ส่งการ์ดให้แอดมิน)
                // ══════════════════════════════════════════════════════════
                if (msg.equals("[รูปภาพ]")) {
                    responseMessage = "น้องทันใจได้รับรูปแล้วครับ 📸 ทยอยส่งมาให้ครบ 4-5 รูปได้เลยนะครับ\n" +
                            "(หากส่งครบแล้ว รบกวนพิมพ์บอกแอดมินว่า **'ครบแล้ว'** ด้วยนะครับ ✨)";
                    break;
                }

                boolean isImageBatchReceived = msg.contains("ครบ") || msg.contains("ส่งแล้ว") || msg.contains("เรียบร้อย");
                if (!isImageBatchReceived) {
                    responseMessage = handleRetryLogic(userState,
                            "น้องทันใจกำลังรอรูปรอบเครื่องอยู่นะครับ 📸\n(หากส่งรูปครบแล้ว พิมพ์บอกแอดมินว่า **'ครบแล้ว'** ได้เลยครับ ✨)");
                    break;
                }

                responseMessage = handOverToAdmin(userState,
                        "ได้รับรูปรอบเครื่องเรียบร้อยครับ 📸 น้องทันใจคัดกรองข้อมูลเบื้องต้นครบแล้ว " +
                                "เดี๋ยวแอดมินเข้ามาตรวจสอบสภาพเครื่องและแจ้งรายละเอียดการจำนำให้นะครับ");
                break;

            // ══════════════════════════════════════════════════════════
            case ADMIN_MODE: // แอดมินดูแลอยู่ → บอทเงียบ
            case "ADMIN_PHOTO_CHECK":
            case "REJECTED":
                // ══════════════════════════════════════════════════════════
                return null;

            // ══════════════════════════════════════════════════════════
            default:
                // state ที่ flow นี้ไม่มี (เช่น สเต็ปท้ายของผ่อนบอลลูนที่ค้างมาจากข้อมูลเก่า)
                // → เริ่มคัดกรองจำนำ iCloud ใหม่ตั้งแต่ถามรุ่น แทนการปล่อยให้ลูกค้าค้าง
                // ══════════════════════════════════════════════════════════
                log.warn("🔒 [iCloud] พบ state ที่ flow จำนำ iCloud ไม่รู้จัก userId={} state={} → เริ่มคัดกรองใหม่",
                        userState.getLineUserId(), state);
                responseMessage = greetAndAskModel(userState);
                break;
        }

        return saveAndReturn(userState, msg, responseMessage);
    }

    private String greetAndAskModel(UserState userState) {
        userState.setRetryCount(0);
        userState.setCurrentState("STEP_2_CAPACITY");
        return "สวัสดีครับ 🙏😊 น้องทันใจยินดีให้บริการ **จำนำ iCloud** 🔒 ครับ ขออนุญาตสอบถามข้อมูลเบื้องต้นนะครับ\n" +
                "👉 ลูกค้าใช้ไอโฟน **รุ่นไหน** ครับ? (เช่น 13 Pro Max, 15 Pro, 16)";
    }

    private String saveAndReturn(UserState userState, String msg, String responseMessage) {
        if (responseMessage != null) {
            userState.setLastUserMessage(msg);
        }
        updateFollowUpReminder(userState, responseMessage != null);
        userStateRepository.save(userState);
        return responseMessage;
    }

    /**
     * พักบอท (ADMIN_MODE) ให้แอดมินเข้ามาดูแชทเอง — ⚠️ ไม่ส่งการ์ดใดๆ เข้ากลุ่มแอดมิน
     * จำสเต็ปเดิมไว้ใน previousState เผื่อแอดมินกด "คืนบอท" จากการ์ดอื่น (เช่นการ์ด panic)
     */
    private String handOverToAdmin(UserState userState, String customerMessage) {
        String currentState = userState.getCurrentState();
        if (currentState != null && currentState.startsWith("STEP_")) {
            userState.setPreviousState(currentState);
        }
        userState.setCurrentState(ADMIN_MODE);
        userState.setRetryCount(0);
        log.info("🔒 [iCloud] พักบอทให้แอดมินดูแลต่อ (ไม่ส่งการ์ด) userId={} fromState={}",
                userState.getLineUserId(), currentState);
        return getWaitMessage(customerMessage);
    }

    /** ตอบไม่ชัดครบ 2 ครั้ง → พักบอทให้แอดมินดูแลต่อ (ไม่ส่งการ์ด) ไม่งั้นถามซ้ำ */
    private String handleRetryLogic(UserState userState, String retryPrompt) {
        int currentRetry = (userState.getRetryCount() != null ? userState.getRetryCount() : 0) + 1;
        if (currentRetry >= MAX_RETRY_ATTEMPTS) {
            return handOverToAdmin(userState,
                    "น้องทันใจดูเหมือนจะยังไม่เข้าใจข้อมูลส่วนนี้ 😅 เพื่อความรวดเร็ว เดี๋ยวแอดมินเข้ามาช่วยดูแลเคสนี้ให้นะครับ");
        }
        userState.setRetryCount(currentRetry);
        return retryPrompt;
    }

    private Integer extractAge(String msg, String lastMessage) {
        Integer age = aiDataExtractorService.extractInfo(msg, lastMessage).age();
        if (age == null || age == 0) {
            try {
                age = Integer.parseInt(msg.replaceAll("[^0-9]", ""));
            } catch (NumberFormatException ignored) {
                // ไม่มีตัวเลขในข้อความ → ให้ retry ถามใหม่
            }
        }
        return age;
    }

    private boolean isUnknown(String value) {
        return value == null || value.isBlank() || "unknown".equalsIgnoreCase(value.trim());
    }

    // ตัวเตือนลูกค้าเงียบ (CustomerFollowUpReminderScheduler) ทำงานตอนรอรูปรอบเครื่องเหมือนผ่อนบอลลูน
    private void updateFollowUpReminder(UserState userState, boolean botAskedCustomerToContinue) {
        if (!PHOTO_STATE.equals(userState.getCurrentState())) {
            userState.setFollowUpReminderStartedAt(null);
            userState.setFollowUpReminderSent(false);
            return;
        }
        if (botAskedCustomerToContinue) {
            userState.setFollowUpReminderStartedAt(LocalDateTime.now(BANGKOK_ZONE));
            userState.setFollowUpReminderSent(false);
        }
    }

    private boolean isBusinessHours() {
        LocalTime now = LocalTime.now(BANGKOK_ZONE);
        return !now.isBefore(SHOP_OPEN_TIME) && !now.isAfter(SHOP_CLOSE_TIME);
    }

    private String getWaitMessage(String prefixText) {
        if (isBusinessHours()) {
            return prefixText + " รบกวนรอสักครู่นะครับ ⏳";
        }
        return prefixText + "\n\nแต่ตอนนี้นอกเวลาทำการแล้ว (เปิด 08:30 - 19:00 น.) พรุ่งนี้เช้าเวลา 08:30 น. แอดมินจะรีบเข้ามาดูแลให้เป็นคิวแรกเลยนะครับ 🙏💤";
    }
}
