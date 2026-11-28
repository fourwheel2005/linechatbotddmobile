package com.example.linechatbotddmobile.util;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

/**
 * ข้อความตอบกลับลูกค้าที่ต้องการแยกเป็น "หลายบับเบิล" ใน reply ครั้งเดียว
 *
 * flow คืนค่าเป็น String ก้อนเดียวเสมอ — ถ้าอยากให้ลูกค้าเห็นเป็นหลายบับเบิล (เหมือนแอดมินพิมพ์ส่งทีละก้อน)
 * ให้ต่อด้วย {@link #bubbles(String...)} แล้ว LineWebhookController จะแยกกลับด้วย {@link #split(String)}
 * ใช้ reply (ฟรี) ไม่ใช่ push จึงไม่กินโควตาข้อความของ LINE OA
 */
public final class ChatReply {

    /** ตัวคั่นภายใน — ห้ามให้ลูกค้าเห็น (controller แยกออกก่อนส่งทุกครั้ง) */
    static final String BUBBLE_BREAK = "\n[[BUBBLE_BREAK]]\n";

    /** LINE รับได้สูงสุด 5 message ต่อ 1 reply */
    static final int MAX_BUBBLES_PER_REPLY = 5;

    private ChatReply() {
    }

    public static String bubbles(String... texts) {
        return String.join(BUBBLE_BREAK, texts);
    }

    /**
     * แยกข้อความเป็นบับเบิล (ตัดก้อนว่างทิ้ง) — ถ้าเกิน 5 ก้อน ก้อนที่เกินจะถูกรวมไว้ในก้อนสุดท้าย
     * ไม่ให้ข้อความหายไปเฉยๆ
     */
    public static List<String> split(String text) {
        if (text == null) return List.of();
        List<String> parts = new ArrayList<>(Arrays.stream(text.split(java.util.regex.Pattern.quote(BUBBLE_BREAK)))
                .map(String::trim)
                .filter(part -> !part.isEmpty())
                .toList());
        if (parts.size() <= MAX_BUBBLES_PER_REPLY) return parts;

        List<String> limited = new ArrayList<>(parts.subList(0, MAX_BUBBLES_PER_REPLY - 1));
        limited.add(String.join("\n\n", parts.subList(MAX_BUBBLES_PER_REPLY - 1, parts.size())));
        return limited;
    }
}
