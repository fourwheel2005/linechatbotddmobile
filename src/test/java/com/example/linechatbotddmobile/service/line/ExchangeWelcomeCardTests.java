package com.example.linechatbotddmobile.service.line;

import com.example.linechatbotddmobile.config.BotProfile;
import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.linecorp.bot.client.base.Result;
import com.linecorp.bot.messaging.client.MessagingApiClient;
import com.linecorp.bot.messaging.model.FlexContainer;
import com.linecorp.bot.messaging.model.FlexMessage;
import com.linecorp.bot.messaging.model.PushMessageRequest;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.mockito.Mockito;
import org.springframework.core.io.ClassPathResource;
import org.springframework.test.util.ReflectionTestUtils;

import java.util.UUID;
import java.util.concurrent.CompletableFuture;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/** การ์ดต้อนรับของ OA ไอโฟนแลกเงิน · กันการ์ดซ้ำ · ไม่มีกลุ่มแอดมิน = ไม่ยิง LINE */
class ExchangeWelcomeCardTests {

    private final ObjectMapper mapper = new ObjectMapper().configure(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES, false);
    private final MessagingApiClient client = Mockito.mock(MessagingApiClient.class);

    private LineMessageService service(BotProfile profile) {
        LineMessageService s = new LineMessageService(client, mapper, profile);
        ReflectionTestUtils.setField(s, "adminApprovalCardTemplate", new ClassPathResource("flex/admin_approval_card.json"));
        ReflectionTestUtils.setField(s, "emergencyCardTemplate", new ClassPathResource("flex/emergency_card.json"));
        ReflectionTestUtils.setField(s, "successCardTemplate", new ClassPathResource("flex/success_card.json"));
        ReflectionTestUtils.setField(s, "welcomeCardTemplate", new ClassPathResource("flex/welcome_card.json"));
        ReflectionTestUtils.setField(s, "welcomeCardExchangeTemplate", new ClassPathResource("flex/welcome_card_exchange.json"));
        ReflectionTestUtils.setField(s, "icloudPhotoCheckCardTemplate", new ClassPathResource("flex/icloud_photo_check_card.json"));
        s.initTemplates();
        when(client.pushMessage(any(UUID.class), any(PushMessageRequest.class)))
                .thenReturn(CompletableFuture.completedFuture(Mockito.mock(Result.class)));
        return s;
    }

    private PushMessageRequest lastPush(int times) {
        ArgumentCaptor<PushMessageRequest> c = ArgumentCaptor.forClass(PushMessageRequest.class);
        verify(client, times(times)).pushMessage(any(), c.capture());
        return c.getValue();
    }

    private JsonNode cardJson(PushMessageRequest push) throws Exception {
        FlexMessage flex = (FlexMessage) push.messages().get(0);
        return mapper.readTree(mapper.writeValueAsString(flex.contents()));
    }

    @Test
    void exchangeCardHasOnlyTheExchangeButtonThatStartsScreening() throws Exception {
        service(BotProfile.of("exchange", "Cex", "", "")).sendWelcomeCard("U1");

        PushMessageRequest push = lastPush(1);
        assertThat(push.to()).isEqualTo("U1");
        assertThat(((FlexMessage) push.messages().get(0)).altText()).contains("ไอโฟนแลกเงิน");
        JsonNode buttons = cardJson(push).path("footer").path("contents");
        assertThat(buttons).hasSize(1);
        assertThat(buttons.get(0).path("action").path("label").asText()).contains("ไอโฟนแลกเงิน");
        assertThat(buttons.get(0).path("action").path("text").asText()).isEqualTo(BotProfile.EXCHANGE_BUTTON_TEXT);
        assertThat(cardJson(push).toString()).doesNotContain("iCloud").doesNotContain("จำนำ");
    }

    @Test
    void exchangeCardJsonParsesAsLineFlex() throws Exception {
        String json = new String(new ClassPathResource("flex/welcome_card_exchange.json").getInputStream().readAllBytes());
        assertThat(mapper.readValue(json, FlexContainer.class)).isNotNull();
        // ป้ายปุ่ม LINE ยาวไม่เกิน 40 ตัวอักษร
        assertThat(mapper.readTree(json).path("footer").path("contents").get(0).path("action").path("label").asText().length()).isLessThanOrEqualTo(40);
    }

    @Test
    void originalShopStillGetsItsOwnCard() throws Exception {
        service(BotProfile.legacy()).sendWelcomeCard("U1");
        PushMessageRequest push = lastPush(1);
        assertThat(((FlexMessage) push.messages().get(0)).altText()).contains("ร้านทันใจ");
        assertThat(cardJson(push).toString()).contains("สนใจจำนำ iCloud");
    }

    @Test
    void secondWelcomeCardWithin30SecondsIsSkipped() {
        // ลูกค้าใหม่กดลิงก์จาก OA อื่น: เพิ่มเพื่อน (การ์ด) + ข้อความ "ไอโฟนแลกเงิน" (การ์ด) แทบพร้อมกัน → ได้การ์ดใบเดียว
        LineMessageService s = service(BotProfile.of("exchange", "Cex", "", ""));
        s.sendWelcomeCard("U1");
        s.sendWelcomeCard("U1");
        s.sendWelcomeCard("U2");
        verify(client, times(2)).pushMessage(any(), any());
        assertThat(s.sentWelcomeRecently("U1")).isTrue();
    }

    @Test
    void cardToAnUnsetAdminGroupNeverCallsLine() {
        LineMessageService s = service(BotProfile.of("exchange", "", "", ""));
        s.sendEmergencyCard(null, "ผ่อนบอลลูน", "balloon", "ลูกค้า", "U1", "ทดสอบ");
        s.sendAdminApprovalCard(null, "ผ่อนบอลลูน", "balloon", "ลูกค้า", "U1", "รุ่น 15");
        assertThat(s.trySendTextMessage(" ", "x")).isFalse();
        verify(client, never()).pushMessage(any(), any());
    }
}
