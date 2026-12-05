package com.example.linechatbotddmobile.service.ai;

import com.example.linechatbotddmobile.config.BotProfile;
import org.junit.jupiter.api.Test;
import org.springframework.core.io.ClassPathResource;

import java.nio.charset.StandardCharsets;

import static org.assertj.core.api.Assertions.assertThat;

/** system prompt: ร้านทันใจได้ข้อความเดิมทุกตัวอักษร · ไอโฟนแลกเงินไม่มีจำนำ iCloud */
class AiChatServicePromptTests {

    /** บรรทัดเดิมก่อนแยก 2 OA (ห้ามเปลี่ยน — บอทเดิมต้องตอบเหมือนเดิม) */
    private static final String ORIGINAL_LINE =
            "   ทางร้านมี 2 บริการ: \"ผ่อนบอลลูน\" (พิมพ์ 'สนใจผ่อนบอลลูน') และ \"จำนำ iCloud\" (พิมพ์ 'สนใจจำนำ iCloud' เพื่อเข้าสู่ขั้นตอนคัดกรองข้อมูลเบื้องต้น)";

    private static String prompt() throws Exception {
        return new String(new ClassPathResource("prompt/base-system-prompt.st").getInputStream().readAllBytes(), StandardCharsets.UTF_8);
    }

    @Test
    void originalShopPromptIsUnchanged() throws Exception {
        String p = AiChatService.applyProfile(prompt(), BotProfile.legacy());
        assertThat(p).contains(ORIGINAL_LINE).doesNotContain("{{");
        assertThat(p).startsWith("คุณคือ \"น้องทันใจ\"").doesNotContain("น้องดีดี");
    }

    @Test
    void exchangePromptOffersBalloonOnly() throws Exception {
        String p = AiChatService.applyProfile(prompt(), BotProfile.of("exchange", "Cex", "", ""));
        assertThat(p).doesNotContain("{{").doesNotContain("พิมพ์ 'สนใจจำนำ iCloud'");
        assertThat(p).contains("ไอโฟนแลกเงิน").contains("ไม่มีบริการจำนำ iCloud").contains("สนใจผ่อนบอลลูน");
        assertThat(p).startsWith("คุณคือ \"น้องดีดี\"").doesNotContain("น้องทันใจ");
    }
}
