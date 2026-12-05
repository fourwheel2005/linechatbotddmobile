package com.example.linechatbotddmobile.config;

import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import java.util.Arrays;
import java.util.LinkedHashSet;
import java.util.Locale;
import java.util.Set;
import java.util.regex.Pattern;

/**
 * 🧭 โค้ดชุดเดียว รันได้ 2 LINE OA — ต่างกันแค่ค่าตั้งใน .env (flow / เรทราคา / ข้อความ / การ์ดแอดมิน เหมือนกันทุกจุด)
 *
 * <ul>
 *   <li>{@code BOT_PROFILE=default} (หรือไม่ตั้ง) — OA "ร้านทันใจ" เดิม: ผ่อนบอลลูน + จำนำ iCloud ทุกอย่างเหมือนเดิม</li>
 *   <li>{@code BOT_PROFILE=exchange} — OA "ไอโฟนแลกเงิน": ผ่อนบอลลูนอย่างเดียว (ไม่มีจำนำ iCloud)
 *       การ์ดต้อนรับมีปุ่ม "ไอโฟนแลกเงิน" → เข้าคัดกรองบอลลูน · AI ไม่แนะนำบริการจำนำ iCloud</li>
 * </ul>
 *
 * <p>กลุ่มแอดมิน: {@code ADMIN_MAIN_GROUP_ID} (การ์ดจาก flow) / {@code ADMIN_PANIC_GROUP_ID} (ลูกค้าขอคุยกับแอดมิน)
 * หาเลขได้จากการเชิญบอทเข้ากลุ่ม (บอทตอบเลขให้เอง) หรือพิมพ์ {@code /groupid} ในกลุ่ม<br>
 * ไม่ตั้ง: default = กลุ่มเดิมของร้านทันใจ ({@link AdminGroup}) · exchange = ไม่มีกลุ่ม (บอทคุยกับลูกค้าได้ แต่การ์ดเข้ากลุ่มไม่ได้
 * — ตั้งใจไม่ใช้กลุ่มของร้านทันใจ เพราะบอทอีก OA ไม่ได้อยู่ในกลุ่มนั้น)</p>
 */
@Slf4j
@Component
public class BotProfile {

    public enum Mode { DEFAULT, EXCHANGE }

    /** ข้อความที่ปุ่ม "ไอโฟนแลกเงิน" บนการ์ดต้อนรับส่งมา → เริ่มคัดกรองผ่อนบอลลูน */
    public static final String EXCHANGE_BUTTON_TEXT = "สนใจไอโฟนแลกเงิน";

    /** ชื่อที่บอทแทนตัวเองในข้อความถึงลูกค้า + system prompt ของ ChatGPT */
    public static final String DEFAULT_BOT_NAME = "น้องทันใจ";
    public static final String EXCHANGE_BOT_NAME = "น้องดีดี";

    /**
     * บรรทัด {@code &fbclid=…} ที่แอป Facebook แปะท้ายลิงก์ oaMessage (ปุ่ม "เริ่มคัดกรองทาง LINE" บนเว็บหน้า /trade-in)
     * → LINE ใส่ต่อท้ายข้อความในช่องแชท · เว็บขึ้นบรรทัดใหม่ก่อนแล้ว จึงตัดทั้งบรรทัดทิ้งได้ (เฉพาะ OA ไอโฟนแลกเงิน)
     */
    private static final Pattern FBCLID_LINE = Pattern.compile("(?m)^\\s*[?&]?fbclid=\\S*\\s*$");

    private final Mode mode;
    private final String mainGroupId;
    private final String panicGroupId;
    private final Set<String> welcomeTriggers;

    @Autowired
    public BotProfile(@Value("${app.bot.profile:default}") String profile,
                      @Value("${app.admin.main-group-id:}") String mainGroupId,
                      @Value("${app.admin.panic-group-id:}") String panicGroupId,
                      @Value("${app.welcome-card.extra-triggers:}") String extraWelcomeTriggers) {
        this.mode = parseMode(profile);
        String main = blankToNull(mainGroupId);
        String panic = blankToNull(panicGroupId);
        if (mode == Mode.DEFAULT) {
            this.mainGroupId = main != null ? main : AdminGroup.MAIN_GROUP_ID;
            this.panicGroupId = panic != null ? panic : AdminGroup.PANIC_GROUP_ID;
        } else {
            this.mainGroupId = main;
            this.panicGroupId = panic != null ? panic : main;   // ไม่แยกกลุ่ม panic = ใช้กลุ่มหลัก
        }
        Set<String> triggers = new LinkedHashSet<>(mode == Mode.EXCHANGE ? Set.of("ไอโฟนแลกเงิน") : Set.of("ทันใจทันใช้"));
        Arrays.stream(extraWelcomeTriggers == null ? new String[0] : extraWelcomeTriggers.split(","))
                .map(String::trim).filter(s -> !s.isEmpty()).forEach(triggers::add);
        this.welcomeTriggers = Set.copyOf(triggers);

        log.info("🧭 BOT_PROFILE={} · ชื่อบอท={} · จำนำ iCloud={} · กลุ่มแอดมินหลัก={} · กลุ่ม panic={} · ข้อความเปิดการ์ดต้อนรับ={}",
                mode, botName(), icloudEnabled() ? "เปิด" : "ปิด", describe(this.mainGroupId), describe(this.panicGroupId), welcomeTriggers);
        if (this.mainGroupId == null) {
            log.error("⚠️ ยังไม่ได้ตั้ง ADMIN_MAIN_GROUP_ID — การ์ดอนุมัติ/แจ้งเตือนจะเข้ากลุ่มแอดมินไม่ได้"
                    + " · เชิญบอทเข้ากลุ่มแอดมิน (บอทจะตอบเลขกลุ่มให้) หรือพิมพ์ /groupid ในกลุ่ม แล้วใส่ใน .env และ restart");
        }
    }

    /** สำหรับเทสต์ / ค่าที่ตั้งเอง */
    public static BotProfile of(String profile, String mainGroupId, String panicGroupId, String extraWelcomeTriggers) {
        return new BotProfile(profile, mainGroupId, panicGroupId, extraWelcomeTriggers);
    }

    /** OA ร้านทันใจเดิม (ค่าเริ่มต้นทุกอย่าง) */
    public static BotProfile legacy() {
        return of("default", "", "", "");
    }

    /** ชื่อแทนตัวบอท: ร้านทันใจ = "น้องทันใจ" · ไอโฟนแลกเงิน = "น้องดีดี" */
    public String botName() {
        return mode == Mode.EXCHANGE ? EXCHANGE_BOT_NAME : DEFAULT_BOT_NAME;
    }

    public Mode mode() {
        return mode;
    }

    public boolean isExchange() {
        return mode == Mode.EXCHANGE;
    }

    /** บริการจำนำ iCloud เปิดไหม (OA ไอโฟนแลกเงิน = ปิด) */
    public boolean icloudEnabled() {
        return mode == Mode.DEFAULT;
    }

    /** กลุ่มที่รับการ์ดจาก flow (อนุมัติ / ตรวจรูป / emergency / AI ตอบไม่ได้) · null = ยังไม่ได้ตั้ง */
    public String mainGroupId() {
        return mainGroupId;
    }

    /** กลุ่มที่รับเคสลูกค้าขอคุยกับแอดมินโดยตรง · null = ยังไม่ได้ตั้ง */
    public String panicGroupId() {
        return panicGroupId;
    }

    /** ข้อความ (จากปุ่มริชเมนู/ลิงก์) ที่ต้องตอบด้วยการ์ดต้อนรับ — ยกเว้นจาก panic mode ด้วย */
    public boolean isWelcomeMenuTrigger(String userMessage) {
        if (userMessage == null) return false;
        String msg = mode == Mode.EXCHANGE ? FBCLID_LINE.matcher(userMessage).replaceAll("") : userMessage;
        return welcomeTriggers.contains(msg.trim());
    }

    public Set<String> welcomeTriggers() {
        return welcomeTriggers;
    }

    static Mode parseMode(String profile) {
        String p = profile == null ? "" : profile.trim().toLowerCase(Locale.ROOT);
        return switch (p) {
            case "", "default" -> Mode.DEFAULT;
            case "exchange" -> Mode.EXCHANGE;
            default -> throw new IllegalArgumentException("BOT_PROFILE ไม่รู้จัก: '" + profile + "' (ใช้ default หรือ exchange)");
        };
    }

    private static String blankToNull(String s) {
        return s == null || s.isBlank() ? null : s.trim();
    }

    private static String describe(String groupId) {
        return groupId == null ? "(ยังไม่ได้ตั้ง)" : groupId;
    }
}
