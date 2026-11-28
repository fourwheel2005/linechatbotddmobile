package com.example.linechatbotddmobile.util;

import java.util.Locale;
import java.util.regex.Pattern;

/**
 * ตัดสิน "รุ่นไอโฟน" ที่ลูกค้าแจ้งมา จากคำตอบของ AI + ข้อความที่ลูกค้าพิมพ์จริง
 *
 * ใช้ร่วมกันทุก flow ที่ถามรุ่นเครื่อง (ผ่อนบอลลูน / จำนำ iCloud) เพื่อให้อ่านรุ่นได้ตรงกันทุกบริการ
 * — เดิมโค้ดชุดนี้อยู่ใน BalloonFlowService เท่านั้น ย้ายออกมาตอนเพิ่ม flow จำนำ iCloud
 */
public final class IphoneModelResolver {

    // 📱 iPhone Duo — ชื่อรุ่นจริงไม่มีตัวเลข จึงเก็บเป็น "Duo" ชื่อเดียวเสมอ
    //    ("18 Duo" ที่เคยใช้เป็นชื่อชั่วคราว ยังถูกรวมมาที่ชื่อนี้ กันลูกค้าที่บันทึกรุ่นไว้ก่อนหน้าหาราคาไม่เจอ)
    public static final String DUO_MODEL = "Duo";
    private static final Pattern DUO_WORD = Pattern.compile("duo|ดูโอ");

    // คำนำหน้าที่ลูกค้าชอบพิมพ์ก่อนเลขรุ่น ("iphone 14 plus", "ไอโฟน14") — ตัดออกก่อนอ่านเลขรุ่น
    private static final Pattern PHONE_PREFIX = Pattern.compile("^(?:iphone|ไอโฟน|ไอ|ip)\\s*");

    // รุ่นย่อยภาษาไทย — "โปร" ต้องไม่ใช่ "โปรโมชั่น"
    private static final Pattern THAI_PRO_MAX = Pattern.compile("โปร\\s*แม็?[กค]");
    private static final Pattern THAI_PRO = Pattern.compile("โปร(?!โม)");

    // รุ่นย่อยที่พิมพ์ "ติดหลังเลขรุ่นทันที" เท่านั้นจึงนับว่าลูกค้าระบุมาจริง
    // ใช้ตัดสินว่าจะทับคำตอบของ AI ที่ส่งมาแค่เลขรุ่นหรือไม่ ("15 promotion" / "15 มีโปรไหม" ไม่นับ)
    private static final Pattern EXPLICIT_SUB_MODEL = Pattern.compile(
            "^1[1-8]\\s*(?:e\\b|pro\\s*max|promax|pm\\b|pro(?!mo)|p\\b|plus|mini|air|โปร(?!โม)|พลัส|มินิ|แอร์)");

    private IphoneModelResolver() {
    }

    /**
     * ตัดสินรุ่นสุดท้ายจากคำตอบของ AI + ข้อความที่ลูกค้าพิมพ์จริง
     *  1) มีคำว่า Duo/ดูโอ (ฝั่งไหนก็ได้) → "Duo" เสมอ — กัน AI เติมเลข 18 หรือตัดคำว่า Duo ทิ้ง
     *     (ถ้าเหลือแค่ "18" ลูกค้าจะโดนเสนอราคาของ iPhone 18 แทน iPhone Duo)
     *  2) AI สกัดไม่ได้ → เดาจากข้อความดิบ (ตาข่ายรับตอน OpenAI ล่ม)
     *  3) AI ตอบมาแค่เลขรุ่น แต่ลูกค้าพิมพ์รุ่นย่อยติดหลังเลขชัดเจน → ใช้รุ่นที่ละเอียดกว่า
     *     (AI ตอบ "14" ทั้งที่ลูกค้าพิมพ์ "14 พลัส" = เสนอราคาต่ำกว่าจริง)
     *  นอกนั้นเชื่อ AI ทุกกรณี
     *
     * @return ชื่อรุ่น หรือ null ถ้าอ่านรุ่นไม่ได้เลย
     */
    public static String resolve(String aiModel, String msg) {
        boolean aiFailed = aiModel == null || aiModel.isBlank() || "unknown".equalsIgnoreCase(aiModel.trim());
        if (mentionsDuo(msg.toLowerCase(Locale.ROOT))
                || (!aiFailed && mentionsDuo(aiModel.toLowerCase(Locale.ROOT)))) {
            return DUO_MODEL;
        }
        if (aiFailed) return guessFromRawMessage(msg);

        String aiTrimmed = aiModel.trim();
        if (aiTrimmed.matches("1[1-8]") && EXPLICIT_SUB_MODEL.matcher(stripPhonePrefix(msg)).find()) {
            String guessed = guessFromRawMessage(msg);
            if (guessed != null && guessed.startsWith(aiTrimmed) && !guessed.equals(aiTrimmed)) return guessed;
        }
        return aiModel;
    }

    /** ชื่อรุ่นที่แสดงให้ลูกค้าเห็น — รวมชื่อชั่วคราว "18 Duo" ให้เป็น "Duo" ตามชื่อรุ่นจริง */
    public static String displayName(String deviceModel) {
        if (deviceModel != null && mentionsDuo(deviceModel.toLowerCase(Locale.ROOT))) return DUO_MODEL;
        return deviceModel;
    }

    /**
     * เดารุ่นจากข้อความดิบ ใช้เป็นตาข่ายรับเมื่อ AI สกัดรุ่นไม่ได้ (OpenAI ล่ม / ตอบ unknown)
     *
     * ⚠️ เรียงจากคำเฉพาะเจาะจงที่สุดก่อน — "plus" ต้องมาก่อน "p" ไม่งั้น "14 Plus" กลายเป็น "14 Pro"
     *    และต้อง lowercase ก่อนเทียบ ไม่งั้น "13 Pro Max" (ตัวใหญ่) จะกลายเป็นรุ่น "13" เฉยๆ
     */
    static String guessFromRawMessage(String msg) {
        String m = stripPhonePrefix(msg);
        if (mentionsDuo(m)) return DUO_MODEL;
        if (!m.matches("^1[1-8].*")) return null;

        String base = m.substring(0, 2);
        if (m.matches("^1[67]\\s*e\\b.*")) return base + "e";   // 16e / 17e
        if (m.contains("pro max") || m.contains("promax") || m.contains("pm") || THAI_PRO_MAX.matcher(m).find()) return base + " Pro Max";
        if (m.contains("plus") || m.contains("พลัส")) return base + " Plus";
        if (m.contains("mini") || m.contains("มินิ")) return base + " mini";
        if (m.contains("air") || m.contains("แอร์")) return base + " Air";
        if (m.contains("pro") || THAI_PRO.matcher(m).find() || m.matches("^1[1-8]\\s*p\\b.*")) return base + " Pro";
        return base;
    }

    private static boolean mentionsDuo(String lowerCaseText) {
        return DUO_WORD.matcher(lowerCaseText).find();
    }

    private static String stripPhonePrefix(String msg) {
        String m = msg.toLowerCase(Locale.ROOT).replaceAll("\\s+", " ").trim();
        return PHONE_PREFIX.matcher(m).replaceFirst("");
    }
}
