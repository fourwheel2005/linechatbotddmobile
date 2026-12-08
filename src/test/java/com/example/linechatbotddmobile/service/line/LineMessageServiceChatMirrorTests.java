package com.example.linechatbotddmobile.service.line;

import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.linecorp.bot.client.base.Result;
import com.linecorp.bot.messaging.client.MessagingApiClient;
import com.linecorp.bot.messaging.model.FlexMessage;
import com.linecorp.bot.messaging.model.ImageMessage;
import com.linecorp.bot.messaging.model.Message;
import com.linecorp.bot.messaging.model.PushMessageRequest;
import com.linecorp.bot.messaging.model.TextMessage;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.mockito.Mockito;
import org.springframework.core.io.ClassPathResource;
import org.springframework.test.util.ReflectionTestUtils;

import java.util.List;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

/**
 * ทุก push ที่ LINE รับแล้ว → ส่งสำเนาให้ระบบแชท ({@link ChatMirror}) ; LINE ไม่รับ = ไม่มีสำเนา (ลูกค้าไม่ได้เห็นข้อความนั้น)
 * และสำเนาที่มีปัญหาต้องไม่เปลี่ยนผลของการส่งจริง
 */
class LineMessageServiceChatMirrorTests {

    private MessagingApiClient client;
    private ChatMirror mirror;
    private LineMessageService service;

    @BeforeEach
    void setUp() {
        client = Mockito.mock(MessagingApiClient.class);
        mirror = Mockito.mock(ChatMirror.class);
        ObjectMapper mapper = new ObjectMapper().configure(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES, false);
        service = new LineMessageService(client, mapper, com.example.linechatbotddmobile.config.BotProfile.legacy());
        service.setChatMirror(mirror);
        ReflectionTestUtils.setField(service, "adminApprovalCardTemplate", new ClassPathResource("flex/admin_approval_card.json"));
        ReflectionTestUtils.setField(service, "emergencyCardTemplate", new ClassPathResource("flex/emergency_card.json"));
        ReflectionTestUtils.setField(service, "successCardTemplate", new ClassPathResource("flex/success_card.json"));
        ReflectionTestUtils.setField(service, "welcomeCardTemplate", new ClassPathResource("flex/welcome_card.json"));
        ReflectionTestUtils.setField(service, "icloudPhotoCheckCardTemplate", new ClassPathResource("flex/icloud_photo_check_card.json"));
        service.initTemplates();
    }

    private void lineAccepts() {
        when(client.pushMessage(any(UUID.class), any(PushMessageRequest.class)))
                .thenReturn(CompletableFuture.completedFuture(Mockito.mock(Result.class)));
    }

    private void lineRejects() {
        when(client.pushMessage(any(UUID.class), any(PushMessageRequest.class)))
                .thenReturn(CompletableFuture.failedFuture(new IllegalStateException("LINE says no")));
    }

    @SuppressWarnings("unchecked")
    private List<Message> copied(String to) {
        ArgumentCaptor<List<Message>> messages = ArgumentCaptor.forClass(List.class);
        verify(mirror).pushed(eq(to), messages.capture());
        return messages.getValue();
    }

    @Test
    void textsPushedToACustomer_areCopied_afterLineAcceptsThem() {
        lineAccepts();

        assertThat(service.trySendTextMessages("U1", List.of("ก้อนแรก", "ก้อนสอง"))).isTrue();

        assertThat(copied("U1")).extracting(m -> ((TextMessage) m).text()).containsExactly("ก้อนแรก", "ก้อนสอง");
    }

    @Test
    void picturesPushedToACustomer_areCopied() {
        lineAccepts();

        service.sendImages("U1", List.of("https://bot.example/a.jpg", "https://bot.example/b.jpg"));

        assertThat(copied("U1")).hasSize(2).allSatisfy(m -> assertThat(m).isInstanceOf(ImageMessage.class));
    }

    @Test
    void welcomeCardPushedToACustomer_isCopied() {
        lineAccepts();

        service.sendWelcomeCard("U1");

        assertThat(copied("U1")).singleElement().isInstanceOf(FlexMessage.class);
    }

    @Test
    void whatLineRefuses_isNotCopied() {
        lineRejects();

        assertThat(service.trySendTextMessage("U1", "สวัสดี")).isFalse();

        verifyNoInteractions(mirror);
    }

    @Test
    void aFailingCopy_doesNotTurnASentMessageIntoAFailedOne() {
        lineAccepts();
        doThrow(new IllegalStateException("mirror broke")).when(mirror).pushed(any(), any());

        assertThat(service.trySendTextMessage("U1", "สวัสดี")).isTrue();
    }

    @Test
    void withoutAMirror_pushWorksAsBefore() {
        lineAccepts();
        LineMessageService plain = new LineMessageService(client,
                new ObjectMapper().configure(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES, false),
                com.example.linechatbotddmobile.config.BotProfile.legacy());

        assertThat(plain.trySendTextMessage("U1", "สวัสดี")).isTrue();
    }
}
