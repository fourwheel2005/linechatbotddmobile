package com.example.linechatbotddmobile.service.flow;

import com.example.linechatbotddmobile.config.AdminGroup;
import com.example.linechatbotddmobile.dto.ExtractedData;
import com.example.linechatbotddmobile.entity.UserState;
import com.example.linechatbotddmobile.repository.UserStateRepository;
import com.example.linechatbotddmobile.service.ai.AiDataExtractorService;
import com.example.linechatbotddmobile.service.ai.AiScreeningService;
import com.example.linechatbotddmobile.service.ai.AiScreeningService.ScreeningAnswer;
import com.example.linechatbotddmobile.service.line.LineMessageService;
import com.example.linechatbotddmobile.service.line.LineProfileService;
import com.example.linechatbotddmobile.util.ChatReply;
import com.example.linechatbotddmobile.util.IphoneModelPolicy;
import com.example.linechatbotddmobile.util.IphoneModelResolver;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

import java.time.LocalTime;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 🔒 flow คัดกรองลูกค้า "จำนำ iCloud" — ใช้ข้อความตามสคริปต์ที่แอดมินใช้คุยกับลูกค้าจริง
 *
 *   1) ทักทาย + ถาม รุ่น/ความจุ, จังหวัด, อายุ (ถามพร้อมกัน ลูกค้าตอบรวดเดียวหรือแยกหลายข้อความก็ได้)
 *   2) ถาม เคยซ่อม / มีการชำรุด
 *   3) ถาม ติดผ่อนร้าน / ติดจำนำไอคราว / ติดรีไฟแนนซ์
 *   4) ขอแคปการตั้งค่าหน้าหลัก + รูปรอบเครื่อง (แนบรูปคู่มือ 2 รูป)
 *   5) ลูกค้าส่งรูปชุดแรกเข้ามา → ส่ง "การ์ดตรวจรูปรอบเครื่อง 🔒 จำนำ iCloud" เข้ากลุ่มแอดมิน 1 ใบ
 *      แล้วพักบอทที่ ADMIN_PHOTO_CHECK (ปุ่ม ✅ รูปผ่าน / ❌ ไม่ผ่าน จัดการที่ LineWebhookController)
 *
 * ⚠️ ตามที่ร้านกำหนด:
 *    - การ์ดแอดมินมี "ใบเดียว" คือการ์ดตรวจรูปรอบเครื่อง — ทางออกอื่นทั้งหมด (ไม่ผ่านเกณฑ์ / ตอบไม่ชัด)
 *      ไม่ส่งการ์ด แอดมินเข้ามาดูแชทและจัดการเอง (พักบอทที่ ADMIN_MODE)
 *    - ไม่ต้องให้ลูกค้าพิมพ์ "ครบแล้ว" — การ์ดออกเองตอนรูปชุดแรกมาถึง รูปที่ส่งตามมาไม่ทำให้การ์ดซ้ำ
 *
 * ชื่อ state ใช้ชื่อเดิมของ flow เวอร์ชันก่อน (เวอร์ชันถามทีละข้อ) เพื่อให้ลูกค้าที่คุยค้างอยู่ตอน deploy
 * เดินต่อได้โดยไม่สะดุด และขึ้นต้นด้วย STEP_ ให้ระบบส่วนกลาง (เช็คคุยค้างกลาง flow / ปุ่มคืนบอท) ทำงานได้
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

    // ── state ของ flow ──────────────────────────────────────────────
    static final String START_STATE = "STEP_1_INFO";
    static final String BASIC_INFO_STATE = "STEP_2_CAPACITY";        // รอ รุ่น/ความจุ/จังหวัด/อายุ
    static final String CONDITION_STATE = "STEP_6_FACEID";           // รอคำตอบ เคยซ่อม/ชำรุด
    static final String INSTALLMENT_STATE = "STEP_8_DEVICE_PHOTOS";  // รอคำตอบ ติดผ่อน/จำนำ/รีไฟแนนซ์
    static final String PHOTO_WAIT_STATE = "STEP_9_ICLOUD_PHOTOS";    // ขอรูปแล้ว รอรูปชุดแรก
    static final String ADMIN_MODE = "ADMIN_MODE";
    static final String ADMIN_PHOTO_CHECK = "ADMIN_PHOTO_CHECK";      // ส่งการ์ดแล้ว รอแอดมินกดปุ่ม
    static final String IMAGE_MESSAGE = "[รูปภาพ]";                    // LineWebhookController ส่งคำนี้แทนรูปที่ลูกค้าส่ง

    // state ของ flow เวอร์ชันก่อน (ถามทีละข้อ) — รับไว้เฉพาะลูกค้าที่ค้างอยู่ตอน deploy
    private static final String LEGACY_PROVINCE_STATE = "STEP_3_PROVINCE";
    private static final String LEGACY_AGE_STATE = "STEP_4_AGE";
    private static final String LEGACY_REPAIR_STATE = "STEP_5_REPAIR";
    private static final String LEGACY_FACE_ID_STATE = "STEP_7_INSTALLMENT";
    private static final String LEGACY_PHOTO_STATE = "STEP_9_SETTINGS_PHOTO";

    // ── ข้อความตามสคริปต์แอดมิน (ห้ามแก้ถ้อยคำโดยไม่ได้รับแจ้งจากร้าน) ─────────────
    static final String GREETING =
            "สวัสดีครับผม🙏🏻😊 แอดมินขออนุญาตถามรายละเอียดต่างๆ เพื่อคัดกรองและพาทำขั้นตอนนะครับผม";
    static final String ASK_MODEL_AND_CAPACITY = "👉🏻ลูกค้าใช้ไอโฟนรุ่นไหน กี่กิ๊กครับ";
    // ได้รุ่นแล้วแต่ยังขาดความจุ → ถามความจุอย่างเดียว ไม่ต้องทวนชื่อรุ่น (ร้านกำหนด)
    static final String ASK_CAPACITY_ONLY = "👉 ความจุ **กี่ GB** ครับผม? (เช่น 128, 256, 512)";
    static final String ASK_PROVINCE = "👉🏻ลูกค้าอยู่จังหวัดอะไรครับ";
    static final String ASK_AGE = "👉🏻 ลูกค้าอายุเท่าไหร่ครับ";
    static final String CONDITION_QUESTION = "😊เครื่องเคยซ่อมมั้ยครับ\n😊เครื่องมีการชำรุดมั้ยครับ";
    static final String INSTALLMENT_QUESTION = "👉🏻เครื่องลูกค้าติดผ่อนร้านไหมครับ\n👉🏻ติดจำนำไอคราว ติดรีไฟแนนซ์ไหมครับ🙏🏻💕";
    static final String PHOTO_REQUEST = "รบกวนลูกค้าแคปการตั้งค่าหน้าหลัก และถ่ายรูปรอบเครื่องส่งแอดมินนะครับผม 📱☺️";

    // 🪞 คู่มือถ่ายหน้ากระจก + 📸 ตัวอย่างรูปรอบเครื่อง — เรียงตามภาพแชทของแอดมิน (กระจกก่อน)
    static final String MIRROR_PHOTO_GUIDE_IMAGE_URL =
            "https://cdn.jsdelivr.net/gh/fourwheel2005/image@main/mirror-photo-guide.jpg";
    static final String DEVICE_PHOTO_EXAMPLE_IMAGE_URL =
            "https://cdn.jsdelivr.net/gh/fourwheel2005/image@main/checkiphone.jpg";

    // อายุที่ลูกค้าระบุชัดเจน: "อายุ 25", "25 ปี", "25ขวบ"
    // "N ปี" รับเฉพาะเลข 2 หลัก — กัน "เครื่องใช้มา 2 ปี" ถูกอ่านเป็นอายุ 2 ขวบแล้วโดนตัดเกณฑ์
    private static final Pattern EXPLICIT_AGE = Pattern.compile("อายุ\\s*(\\d{1,2})(?!\\d)|(?<!\\d)(\\d{2})\\s*(?:ปี|ขวบ)");
    // "18 ปี" ขึ้นต้นข้อความ = อายุ ไม่ใช่ iPhone 18 (ใช้กันการเดารุ่นจากข้อความดิบตอน AI ล่ม)
    private static final Pattern LEADING_AGE = Pattern.compile("^\\s*1[1-8]\\s*(?:ปี|ขวบ)");
    private static final Pattern NUMBER = Pattern.compile("\\d+");

    private final UserStateRepository userStateRepository;
    private final LineMessageService lineMessageService;
    private final AiDataExtractorService aiDataExtractorService;
    private final AiScreeningService aiScreeningService;
    private final LineProfileService lineProfileService;

    private static final String ADMIN_GROUP_ID = AdminGroup.MAIN_GROUP_ID; // กลุ่มเดียวกับการ์ดผ่อนบอลลูน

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
        String state = userState.getCurrentState() != null ? userState.getCurrentState() : START_STATE;
        String msg = userMessage.trim();

        if (ADMIN_MODE.equals(state) || ADMIN_PHOTO_CHECK.equals(state) || "REJECTED".equals(state)) {
            return null; // แอดมินดูแลอยู่ → บอทเงียบ
        }

        // ปกติข้อความกลุ่มนี้ถูก panic mode ของ LineWebhookController ดักไปก่อนแล้ว
        // ตรงนี้เป็นตาข่ายสำรอง (เช่นข้อความที่มาจากพิกัด Location) — พักบอทเฉยๆ ไม่ส่งการ์ด
        if (msg.matches(".*(แอดมิน|คุยกับคน|อ่านดีๆ|บอกไปแล้ว|บอท|ไม่รู้เรื่อง|อะไรเนี่ย).*")) {
            return saveAndReturn(userState, msg, handOverToAdmin(userState,
                    "รับทราบครับ ขออภัยในความไม่สะดวกนะครับ 🙏🏻 เดี๋ยวแอดมินเข้ามาดูแลต่อให้นะครับ"));
        }

        String reply = switch (state) {
            case START_STATE -> greet(userState);
            case BASIC_INFO_STATE, LEGACY_PROVINCE_STATE, LEGACY_AGE_STATE, LEGACY_REPAIR_STATE ->
                    collectBasicInfo(userState, msg);
            case CONDITION_STATE -> screenCondition(userState, msg);
            case LEGACY_FACE_ID_STATE -> askInstallment(userState); // เวอร์ชันนี้ไม่ถาม Face ID แล้ว
            case INSTALLMENT_STATE -> screenInstallment(userState, msg);
            case PHOTO_WAIT_STATE, LEGACY_PHOTO_STATE -> receivePhotos(userState, msg); // เวอร์ชันแรกก็รอรูปที่สเต็ปนี้
            default -> {
                // state ที่ flow นี้ไม่มี (เช่น สเต็ปท้ายของผ่อนบอลลูน) → เริ่มคัดกรองใหม่ แทนการปล่อยลูกค้าค้าง
                log.warn("🔒 [iCloud] state ที่ไม่รู้จัก userId={} state={} → เริ่มคัดกรองใหม่",
                        userState.getLineUserId(), state);
                yield greet(userState);
            }
        };

        return saveAndReturn(userState, msg, reply);
    }

    // ══════════════════════════════════════════════════════════
    // 1) ทักทาย + ถามข้อมูลพื้นฐาน 3 ข้อ (2 บับเบิลตามสคริปต์)
    // ══════════════════════════════════════════════════════════
    private String greet(UserState userState) {
        // ล้างข้อมูลจากรอบก่อน — flow นี้ถามเฉพาะข้อที่ยังขาด ถ้าไม่ล้าง ลูกค้าเก่าจะโดนข้ามคำถาม
        userState.setDeviceModel(null);
        userState.setCapacity(null);
        userState.setProvince(null);
        userState.setAge(null);
        userState.setRetryCount(0);
        userState.setCurrentState(BASIC_INFO_STATE);
        return ChatReply.bubbles(GREETING, String.join("\n\n", ASK_MODEL_AND_CAPACITY, ASK_PROVINCE, ASK_AGE));
    }

    // ══════════════════════════════════════════════════════════
    // รับ รุ่น/ความจุ/จังหวัด/อายุ — เก็บเท่าที่ได้ แล้วถามเฉพาะข้อที่ยังขาด
    // ══════════════════════════════════════════════════════════
    private String collectBasicInfo(UserState userState, String msg) {
        if (IphoneModelPolicy.isUnsupportedBelowIphone13Message(msg)) {
            userState.setRetryCount(0);
            return IphoneModelPolicy.UNSUPPORTED_BELOW_IPHONE_13_MESSAGE;
        }

        ExtractedData data = aiDataExtractorService.extractInfo(msg, userState.getLastUserMessage());
        boolean gotNewInfo = false;
        boolean phoneNumbersInThisMessage = false;

        if (userState.getDeviceModel() == null) {
            String model = resolveModel(data.deviceModel(), msg);
            if (model != null) {
                if (IphoneModelPolicy.isUnsupportedBelowIphone13Model(model)) {
                    userState.setRetryCount(0);
                    return IphoneModelPolicy.UNSUPPORTED_BELOW_IPHONE_13_MESSAGE;
                }
                userState.setDeviceModel(model);
                gotNewInfo = true;
                phoneNumbersInThisMessage = true;
            }
        }

        if (userState.getCapacity() == null && !isUnknown(data.capacity())) {
            userState.setCapacity(data.capacity());
            gotNewInfo = true;
            phoneNumbersInThisMessage = true;
        }

        if (userState.getProvince() == null && !isUnknown(data.province())) {
            userState.setProvince(data.province());
            gotNewInfo = true;
        }

        if (userState.getAge() == null) {
            Integer age = resolveAge(data.age(), msg, phoneNumbersInThisMessage);
            if (age != null) {
                if (age < MIN_AGE || age > MAX_AGE) {
                    return handOverToAdmin(userState,
                            "ขอบคุณที่แจ้งนะครับ 🙏🏻 เกณฑ์อายุที่กำหนดอยู่ที่ **18 - 55 ปี** เดี๋ยวแอดมินเข้ามาดูแลต่อให้นะครับ");
                }
                userState.setAge(age);
                gotNewInfo = true;
            }
        }

        List<String> missing = missingBasicInfoQuestions(userState);
        if (missing.isEmpty()) {
            userState.setRetryCount(0);
            userState.setCurrentState(CONDITION_STATE);
            return CONDITION_QUESTION;
        }

        String missingQuestions = String.join("\n\n", missing);
        if (!gotNewInfo) {
            return handleRetryLogic(userState, "รบกวนลูกค้าแจ้งข้อมูลตามนี้นะครับ 🙏🏻\n\n" + missingQuestions);
        }
        // ได้ข้อมูลเพิ่มแล้ว → ถามต่อเฉพาะข้อที่ยังขาด ไม่ทวนสิ่งที่ลูกค้าเพิ่งตอบ
        userState.setRetryCount(0);
        return missingQuestions;
    }

    private List<String> missingBasicInfoQuestions(UserState userState) {
        List<String> questions = new ArrayList<>();
        boolean noModel = userState.getDeviceModel() == null;
        boolean noCapacity = userState.getCapacity() == null;
        if (noModel && noCapacity) {
            questions.add(ASK_MODEL_AND_CAPACITY);
        } else if (noModel) {
            questions.add("👉🏻ลูกค้าใช้ไอโฟนรุ่นไหนครับ");
        } else if (noCapacity) {
            questions.add(ASK_CAPACITY_ONLY);
        }
        if (userState.getProvince() == null) questions.add(ASK_PROVINCE);
        if (userState.getAge() == null) questions.add(ASK_AGE);
        return questions;
    }

    /**
     * อ่านรุ่นแบบเดียวกับผ่อนบอลลูน (IphoneModelResolver) แต่ข้อความของ flow นี้อาจมีอายุปนมาด้วย
     * → ตอน AI ล่ม ห้ามเดา "18 ปี" เป็น iPhone 18
     */
    private String resolveModel(String aiModel, String msg) {
        if (isUnknown(aiModel) && LEADING_AGE.matcher(msg).find()) return null;
        String model = IphoneModelResolver.resolve(aiModel, msg);
        return isUnknown(model) ? null : model;
    }

    /**
     * ใช้อายุจาก AI เป็นหลัก — ถ้า AI ตอบ 0 จะอ่านเองเฉพาะกรณีที่ "ไม่มีทางเป็นเลขอื่น" เท่านั้น
     * (ข้อความนี้อาจมีเลขรุ่น/ความจุปนอยู่ ถ้าเดาผิดลูกค้าจะโดนตัดเกณฑ์อายุทั้งที่ไม่ใช่)
     */
    private Integer resolveAge(Integer aiAge, String msg, boolean phoneNumbersInThisMessage) {
        if (aiAge != null && aiAge > 0) return aiAge;

        String normalized = normalizeThaiDigits(msg);
        Matcher explicit = EXPLICIT_AGE.matcher(normalized);
        if (explicit.find()) {
            return Integer.parseInt(explicit.group(1) != null ? explicit.group(1) : explicit.group(2));
        }
        if (phoneNumbersInThisMessage) return null;

        // ตอบมาเป็นตัวเลข 2 หลักก้อนเดียว เช่น "25" / "25 ครับ" — เว้น 11-18 ที่อาจเป็นเลขรุ่น
        List<String> numbers = NUMBER.matcher(normalized).results().map(java.util.regex.MatchResult::group).toList();
        if (numbers.size() == 1 && numbers.get(0).length() == 2) {
            int value = Integer.parseInt(numbers.get(0));
            if (value < 11 || value > 18) return value;
        }
        return null;
    }

    // ══════════════════════════════════════════════════════════
    // 2) เคยซ่อม / มีการชำรุด
    // ══════════════════════════════════════════════════════════
    private String screenCondition(UserState userState, String msg) {
        ScreeningAnswer answer = aiScreeningService.interpret(AiScreeningService.ScreeningType.CONDITION, msg);
        if (answer == ScreeningAnswer.YES) {
            return handOverToAdmin(userState,
                    "ขอบคุณสำหรับข้อมูลนะครับ 🙏🏻 เรื่องประวัติการซ่อม/สภาพเครื่อง เดี๋ยวแอดมินเข้ามาตรวจสอบให้นะครับ");
        }
        if (answer == ScreeningAnswer.UNCLEAR) {
            return handleRetryLogic(userState,
                    "รบกวนตอบให้แอดมินทราบชัดๆ อีกนิดนะครับ 🙏🏻 เช่น 'ไม่เคยซ่อม ไม่มีชำรุดครับ' หรือ 'ฝาหลังแตกครับ'");
        }
        return askInstallment(userState);
    }

    private String askInstallment(UserState userState) {
        userState.setRetryCount(0);
        userState.setCurrentState(INSTALLMENT_STATE);
        return INSTALLMENT_QUESTION;
    }

    // ══════════════════════════════════════════════════════════
    // 3) ติดผ่อน / ติดจำนำไอคราว / ติดรีไฟแนนซ์
    // ══════════════════════════════════════════════════════════
    private String screenInstallment(UserState userState, String msg) {
        ScreeningAnswer answer = aiScreeningService.interpret(AiScreeningService.ScreeningType.INSTALLMENT, msg);
        if (answer == ScreeningAnswer.YES) {
            return handOverToAdmin(userState,
                    "ขอบคุณสำหรับข้อมูลครับ 🙏🏻 เรื่องการติดผ่อน/ติดจำนำไอคราว/ติดรีไฟแนนซ์ เดี๋ยวแอดมินเข้ามาตรวจสอบให้นะครับ");
        }
        if (answer == ScreeningAnswer.UNCLEAR) {
            return handleRetryLogic(userState,
                    "รบกวนยืนยันอีกครั้งนะครับ 🙏🏻 เช่น 'ไม่ติดอะไรครับ' หรือ 'เครื่องเปล่าครับ'");
        }
        return requestPhotos(userState);
    }

    // ══════════════════════════════════════════════════════════
    // 4) ขอแคปตั้งค่า + รูปรอบเครื่อง → รอรูปชุดแรก
    // ══════════════════════════════════════════════════════════
    private String requestPhotos(UserState userState) {
        userState.setRetryCount(0);
        userState.setPreviousState(null);
        userState.setCurrentState(PHOTO_WAIT_STATE);

        // ส่งข้อความ + รูปคู่มือใน push เดียว ให้ข้อความขึ้นก่อนรูปเหมือนแชทแอดมิน
        boolean sent = lineMessageService.trySendTextWithImages(userState.getLineUserId(), PHOTO_REQUEST,
                List.of(MIRROR_PHOTO_GUIDE_IMAGE_URL, DEVICE_PHOTO_EXAMPLE_IMAGE_URL));
        // push ไม่สำเร็จ → ตอบข้อความทาง reply แทน ลูกค้าจะได้รู้ว่าต้องส่งอะไร (แม้ไม่มีรูปคู่มือ)
        return sent ? null : PHOTO_REQUEST;
    }

    // ══════════════════════════════════════════════════════════
    // 5) รูปชุดแรกมาถึง → ส่งการ์ดตรวจรูปให้แอดมิน 1 ใบ แล้วรอแอดมินกดปุ่ม
    // ══════════════════════════════════════════════════════════
    private String receivePhotos(UserState userState, String msg) {
        if (!IMAGE_MESSAGE.equals(msg)) {
            // ระหว่างรอรูป ข้อความตัวอักษรไม่ต้องตอบ (เหมือนตอนแอดมินดูแล) — ไม่นับเป็นตอบผิด ไม่ส่งการ์ด
            return null;
        }

        userState.setRetryCount(0);
        userState.setPreviousState(PHOTO_WAIT_STATE); // ปุ่ม "คืนบอท" จะพากลับมารอรูปได้
        userState.setCurrentState(ADMIN_PHOTO_CHECK);  // รูปที่ส่งตามมาหลังจากนี้ บอทเงียบ = ไม่มีการ์ดซ้ำ

        String userId = userState.getLineUserId();
        lineMessageService.sendIcloudPhotoCheckCard(
                ADMIN_GROUP_ID,
                lineProfileService.getDisplayName(userId),
                userId,
                describeDevice(userState),
                userState.getProvince(),
                userState.getAge() != null ? userState.getAge() + " ปี" : null);
        log.info("🔒 [iCloud] ได้รับรูปรอบเครื่อง ส่งการ์ดตรวจรูปให้แอดมินแล้ว userId={}", userId);

        return getWaitMessage("ได้รับรูปเรียบร้อยครับ 📸 เดี๋ยวแอดมินตรวจสอบรูปรอบเครื่องให้นะครับ");
    }

    private String describeDevice(UserState userState) {
        String model = userState.getDeviceModel() != null
                ? "iPhone " + IphoneModelResolver.displayName(userState.getDeviceModel())
                : "ไม่ทราบรุ่น";
        return userState.getCapacity() != null ? model + " " + userState.getCapacity() : model;
    }

    // ══════════════════════════════════════════════════════════
    // 🛠️ Helpers
    // ══════════════════════════════════════════════════════════

    private String saveAndReturn(UserState userState, String msg, String reply) {
        if (reply != null) {
            userState.setLastUserMessage(msg);
        }
        // flow นี้ไม่มีขั้นที่ต้องเตือนลูกค้าเงียบ → ล้างตัวเตือนเสมอ (กันค่าค้างจากเวอร์ชันก่อน)
        userState.setFollowUpReminderStartedAt(null);
        userState.setFollowUpReminderSent(false);
        userStateRepository.save(userState);
        return reply;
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
                    "แอดมินขออนุญาตเข้ามาดูแลเคสนี้ต่อให้เองนะครับ 🙏🏻");
        }
        userState.setRetryCount(currentRetry);
        return retryPrompt;
    }

    private boolean isUnknown(String value) {
        return value == null || value.isBlank() || "unknown".equalsIgnoreCase(value.trim());
    }

    private String normalizeThaiDigits(String value) {
        StringBuilder builder = new StringBuilder(value.length());
        for (char c : value.toCharArray()) {
            builder.append(c >= '๐' && c <= '๙' ? (char) ('0' + (c - '๐')) : c);
        }
        return builder.toString();
    }

    private boolean isBusinessHours() {
        LocalTime now = LocalTime.now(BANGKOK_ZONE);
        return !now.isBefore(SHOP_OPEN_TIME) && !now.isAfter(SHOP_CLOSE_TIME);
    }

    private String getWaitMessage(String prefixText) {
        if (isBusinessHours()) {
            return prefixText + " รบกวนรอสักครู่นะครับ ⏳";
        }
        return prefixText + "\n\nแต่ตอนนี้นอกเวลาทำการแล้ว (เปิด 08:30 - 19:00 น.) พรุ่งนี้เช้าเวลา 08:30 น. แอดมินจะรีบเข้ามาดูแลให้เป็นคิวแรกเลยนะครับ 🙏🏻💤";
    }
}
