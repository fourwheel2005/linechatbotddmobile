package com.example.linechatbotddmobile.service.line;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.linecorp.bot.messaging.client.MessagingApiClient;
import com.linecorp.bot.messaging.model.FlexBubble;
import com.linecorp.bot.messaging.model.FlexContainer;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.Mockito;
import org.springframework.core.io.ClassPathResource;
import org.springframework.test.util.ReflectionTestUtils;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * การ์ดตรวจรูปรอบเครื่องของ "จำนำ iCloud" ต้อง:
 *   - เป็น Flex JSON ที่ LINE SDK อ่านได้จริง (ไม่งั้นส่งไม่ออก)
 *   - แยกจากการ์ดผ่อนบอลลูนได้ทันที (หัวการ์ด 🔒 จำนำ iCloud สีน้ำเงิน vs บอลลูนสีส้ม)
 *   - ปุ่มส่ง service=icloud เสมอ (controller ใช้แยกว่าเป็นเคสจำนำ iCloud)
 */
class IcloudPhotoCheckCardTests {

    // ตั้งเหมือน LineConfig.customObjectMapper() ที่ฉีดเข้า LineMessageService จริง (ไม่ fail กับ field ที่ไม่รู้จัก)
    private final ObjectMapper objectMapper = new ObjectMapper()
            .configure(com.fasterxml.jackson.databind.DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES, false);
    private LineMessageService service;

    @BeforeEach
    void setUp() throws Exception {
        service = new LineMessageService(Mockito.mock(MessagingApiClient.class), objectMapper, com.example.linechatbotddmobile.config.BotProfile.legacy());
        ReflectionTestUtils.setField(service, "icloudPhotoCheckCardTemplate", new ClassPathResource("flex/icloud_photo_check_card.json"));
        ReflectionTestUtils.setField(service, "adminApprovalCardTemplate", new ClassPathResource("flex/admin_approval_card.json"));
        ReflectionTestUtils.setField(service, "emergencyCardTemplate", new ClassPathResource("flex/emergency_card.json"));
        ReflectionTestUtils.setField(service, "successCardTemplate", new ClassPathResource("flex/success_card.json"));
        ReflectionTestUtils.setField(service, "welcomeCardTemplate", new ClassPathResource("flex/welcome_card.json"));
        service.initTemplates();
    }

    @Test
    void filledCardIsValidFlexThatTheLineSdkCanRead() throws Exception {
        String json = service.fillIcloudPhotoCheckCard("คุณทดสอบ", "U123", "iPhone 15 Pro Max 256GB", "ราชบุรี", "25 ปี");

        assertThat(json).doesNotContain("{{");
        assertThat(objectMapper.readValue(json, FlexContainer.class)).isInstanceOf(FlexBubble.class);
    }

    @Test
    void existingBalloonCardParsesTheSameWaySoTheCheckIsMeaningful() throws Exception {
        String balloon = new String(new ClassPathResource("flex/admin_approval_card.json").getInputStream().readAllBytes(),
                java.nio.charset.StandardCharsets.UTF_8);
        assertThat(objectMapper.readValue(balloon, FlexContainer.class)).isInstanceOf(FlexBubble.class);
    }

    @Test
    void cardIsClearlyMarkedAsIcloudAndLooksDifferentFromTheBalloonCard() throws Exception {
        JsonNode card = objectMapper.readTree(
                service.fillIcloudPhotoCheckCard("คุณทดสอบ", "U123", "iPhone 15 256GB", "ราชบุรี", "25 ปี"));
        JsonNode balloonCard = objectMapper.readTree(new ClassPathResource("flex/admin_approval_card.json").getInputStream());

        assertThat(card.at("/header/contents/0/text").asText()).isEqualTo("🔒 จำนำ iCloud");
        assertThat(card.at("/header/contents/1/text").asText()).contains("รอตรวจรูปรอบเครื่อง");
        assertThat(card.at("/header/backgroundColor").asText())
                .isNotEqualTo(balloonCard.at("/header/backgroundColor").asText());
    }

    @Test
    void buttonsCarryTheIcloudServiceAndTheRightCustomer() throws Exception {
        JsonNode buttons = objectMapper.readTree(
                service.fillIcloudPhotoCheckCard("คุณทดสอบ", "U123", "iPhone 15 256GB", "ราชบุรี", "25 ปี"))
                .at("/footer/contents");

        assertThat(buttons.get(0).at("/action/data").asText()).isEqualTo("action=approve&service=icloud&userId=U123");
        assertThat(buttons.get(0).at("/action/label").asText()).isEqualTo("✅ รูปผ่าน");
        assertThat(buttons.get(0).at("/action/displayText").asText()).contains("🔒 จำนำ iCloud").contains("คุณทดสอบ");
        assertThat(buttons.get(1).at("/action/data").asText()).isEqualTo("action=reject&service=icloud&userId=U123");
        assertThat(buttons.get(1).at("/action/label").asText()).isEqualTo("❌ ไม่ผ่าน");
    }

    @Test
    void unusualCustomerNamesAndMissingDetailsKeepTheCardValid() throws Exception {
        String json = service.fillIcloudPhotoCheckCard("ชื่อ \"แปลก\" \\ ทดสอบ\tแท็บ", "U123", "iPhone 15", null, "");

        JsonNode card = objectMapper.readTree(json); // ต้องไม่พัง
        assertThat(card.at("/body/contents/0/contents/1/text").asText()).isEqualTo("ชื่อ \"แปลก\" \\ ทดสอบ แท็บ");
        assertThat(card.at("/body/contents/2/contents/1/text").asText()).isEqualTo("-"); // จังหวัดไม่มี
        assertThat(card.at("/body/contents/3/contents/1/text").asText()).isEqualTo("-"); // อายุว่าง
        assertThat(objectMapper.readValue(json, FlexContainer.class)).isInstanceOf(FlexBubble.class);
    }
}
