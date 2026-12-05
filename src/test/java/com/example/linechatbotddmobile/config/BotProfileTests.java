package com.example.linechatbotddmobile.config;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** โค้ดชุดเดียว 2 OA: ไม่ตั้งอะไร = ร้านทันใจเดิมทุกอย่าง · exchange = บอลลูนอย่างเดียว + กลุ่มจาก .env */
class BotProfileTests {

    @Test
    void notSetMeansTheOriginalShopExactlyAsBefore() {
        BotProfile p = BotProfile.legacy();
        assertThat(p.isExchange()).isFalse();
        assertThat(p.icloudEnabled()).isTrue();
        assertThat(p.mainGroupId()).isEqualTo(AdminGroup.MAIN_GROUP_ID);
        assertThat(p.panicGroupId()).isEqualTo(AdminGroup.PANIC_GROUP_ID);
        assertThat(p.welcomeTriggers()).containsExactly("ทันใจทันใช้");
        assertThat(p.botName()).isEqualTo("น้องทันใจ");
        assertThat(BotProfile.of("exchange", "Cex", "", "").botName()).isEqualTo("น้องดีดี");
        assertThat(BotProfile.of("", "", "", "").mode()).isEqualTo(BotProfile.Mode.DEFAULT);
        assertThat(BotProfile.of(" Default ", "", "", "").mode()).isEqualTo(BotProfile.Mode.DEFAULT);
    }

    @Test
    void defaultProfileCanMoveItsGroupsViaEnv() {
        BotProfile p = BotProfile.of("default", " Cnewmain ", "Cnewpanic", "");
        assertThat(p.mainGroupId()).isEqualTo("Cnewmain");
        assertThat(p.panicGroupId()).isEqualTo("Cnewpanic");
    }

    @Test
    void exchangeIsBalloonOnlyAndUsesOnlyItsOwnGroups() {
        BotProfile p = BotProfile.of("EXCHANGE", "Cex", "", "");
        assertThat(p.isExchange()).isTrue();
        assertThat(p.icloudEnabled()).isFalse();
        assertThat(p.mainGroupId()).isEqualTo("Cex");
        assertThat(p.panicGroupId()).as("ไม่ตั้งกลุ่ม panic = ใช้กลุ่มหลัก").isEqualTo("Cex");
        assertThat(p.welcomeTriggers()).containsExactly("ไอโฟนแลกเงิน");

        BotProfile split = BotProfile.of("exchange", "Cex", "Cpanic", "");
        assertThat(split.panicGroupId()).isEqualTo("Cpanic");

        // ยังไม่ได้ตั้งกลุ่ม → ไม่มีกลุ่ม (ห้ามใช้กลุ่มของร้านทันใจ — บอท OA อื่นไม่ได้อยู่ในกลุ่มนั้น) แต่บอทยังรันได้เพื่อขอเลขกลุ่ม
        BotProfile unset = BotProfile.of("exchange", "", "", "");
        assertThat(unset.mainGroupId()).isNull();
        assertThat(unset.panicGroupId()).isNull();
    }

    @Test
    void typoInProfileFailsFastAtStartup() {
        assertThatThrownBy(() -> BotProfile.of("exchnage", "", "", ""))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("exchnage");
    }

    @Test
    void exchangeStartMessageFromTheWebsiteStillWorksWithAFacebookFbclidLine() {
        BotProfile ex = BotProfile.of("exchange", "Cex", "", "");
        assertThat(ex.isWelcomeMenuTrigger("ไอโฟนแลกเงิน\n")).isTrue();
        assertThat(ex.isWelcomeMenuTrigger("ไอโฟนแลกเงิน\n&fbclid=IwZXh0bgNhZW0CMTEAAR2abc_-XYZ")).isTrue();
        assertThat(ex.isWelcomeMenuTrigger("ไอโฟนแลกเงิน\nfbclid=IwZXh0bgNhZW0")).isTrue();
        // ข้อความอื่นที่มี fbclid ไม่ใช่ข้อความเปิดการ์ด
        assertThat(ex.isWelcomeMenuTrigger("สนใจครับ\n&fbclid=IwZXh0")).isFalse();
        assertThat(ex.isWelcomeMenuTrigger("ไอโฟนแลกเงิน fbclid=IwZXh0")).isFalse();
        // ร้านทันใจไม่เปลี่ยน: ต้องตรงตัวเหมือนเดิม
        assertThat(BotProfile.legacy().isWelcomeMenuTrigger("ทันใจทันใช้\n&fbclid=IwZXh0")).isFalse();
        assertThat(BotProfile.legacy().isWelcomeMenuTrigger(" ทันใจทันใช้ ")).isTrue();
    }
}
