package com.example.linechatbotddmobile.service.line;

import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.linecorp.bot.client.base.Result;
import com.linecorp.bot.messaging.client.MessagingApiClient;
import com.linecorp.bot.messaging.client.MessagingApiClientException;
import com.linecorp.bot.messaging.model.PushMessageRequest;
import com.linecorp.bot.messaging.model.PushMessageResponse;
import com.linecorp.bot.messaging.model.TextMessage;
import okhttp3.MediaType;
import okhttp3.Protocol;
import okhttp3.Request;
import okhttp3.Response;
import okhttp3.ResponseBody;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.mockito.Mockito;
import org.springframework.core.io.ClassPathResource;
import org.springframework.test.util.ReflectionTestUtils;

import java.util.List;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutionException;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * push หา LINE ต้อง "รอผล" ทุกครั้ง — เดิมหลายจุดยิงแล้วไม่รอ
 * LINE ปฏิเสธ (เช่นโควตาข้อความ push ของเดือนหมด → HTTP 429) ก็ไม่มีใครรู้ และไม่มี log สักบรรทัด
 * = อาการ "การ์ดอนุมัติไม่ขึ้น / บอทไม่ส่งราคา" แต่ตรวจ log แล้วไม่เจออะไร
 */
class LineMessageServicePushTests {

    private MessagingApiClient client;
    private LineMessageService service;

    @BeforeEach
    void setUp() {
        client = Mockito.mock(MessagingApiClient.class);
        ObjectMapper mapper = new ObjectMapper().configure(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES, false);
        service = new LineMessageService(client, mapper, com.example.linechatbotddmobile.config.BotProfile.legacy());
        ReflectionTestUtils.setField(service, "adminApprovalCardTemplate", new ClassPathResource("flex/admin_approval_card.json"));
        ReflectionTestUtils.setField(service, "emergencyCardTemplate", new ClassPathResource("flex/emergency_card.json"));
        ReflectionTestUtils.setField(service, "successCardTemplate", new ClassPathResource("flex/success_card.json"));
        ReflectionTestUtils.setField(service, "welcomeCardTemplate", new ClassPathResource("flex/welcome_card.json"));
        ReflectionTestUtils.setField(service, "icloudPhotoCheckCardTemplate", new ClassPathResource("flex/icloud_photo_check_card.json"));
        service.initTemplates();
    }

    @Test
    void textPushReportsSuccessOnlyWhenLineAccepts() {
        lineAccepts();
        assertThat(service.trySendTextMessage("U1", "สวัสดี")).isTrue();

        lineRejectsWithMonthlyLimit();
        assertThat(service.trySendTextMessage("U1", "สวัสดี")).isFalse();
    }

    @Test
    void multiBubblePushSendsEveryBubbleInOneRequest() {
        lineAccepts();

        assertThat(service.trySendTextMessages("U1", List.of("ก้อนแรก", "ก้อนสอง"))).isTrue();

        ArgumentCaptor<PushMessageRequest> request = ArgumentCaptor.forClass(PushMessageRequest.class);
        verify(client).pushMessage(any(), request.capture());
        assertThat(request.getValue().to()).isEqualTo("U1");
        assertThat(request.getValue().messages()).extracting(m -> ((TextMessage) m).text())
                .containsExactly("ก้อนแรก", "ก้อนสอง");
    }

    @Test
    void rejectedCardFallsBackToAPlainTextAlert() {
        // การ์ดไม่ผ่าน → ลองส่งข้อความธรรมดาแทน (ถ้าเป็นเพราะโควตาหมด ข้อความสำรองก็ไม่ผ่านเช่นกัน แต่มี log ทั้งคู่)
        lineRejectsWithMonthlyLimit();

        service.sendAdminApprovalCard("G1", "ตรวจสภาพเครื่อง (ผ่อนบอลลูน)", "balloon", "ลูกค้า", "U1", "รุ่น: 15 128GB");

        verify(client, times(2)).pushMessage(any(), any()); // การ์ด 1 + ข้อความสำรอง 1
    }

    @Test
    void successCardKeepsTheSummaryOnSeparateLinesAndIsValidFlex() throws Exception {
        lineAccepts();

        service.sendSuccessCard("G1", "ผ่อนบอลลูน", "balloon", "ลูกค้า \"ทดสอบ\"", "U1",
                "รุ่น: iPhone 15 128GB\nยอดรับซื้อ: 8,000 บ.\nรวมผ่อนทั้งหมด: 17,520 บ.");

        ArgumentCaptor<PushMessageRequest> request = ArgumentCaptor.forClass(PushMessageRequest.class);
        verify(client).pushMessage(any(), request.capture());
        com.linecorp.bot.messaging.model.FlexMessage card =
                (com.linecorp.bot.messaging.model.FlexMessage) request.getValue().messages().get(0);
        String json = new ObjectMapper().writeValueAsString(card.contents());
        assertThat(json)
                .contains("รุ่น: iPhone 15 128GB\\nยอดรับซื้อ: 8,000 บ.\\nรวมผ่อนทั้งหมด: 17,520 บ.")
                .contains("💬 เข้าทำรายการต่อ & ขอเอกสาร")
                .contains("action=take_case&service=balloon&userId=U1");
        assertThat(card.altText()).contains("ลูกค้ายืนยันจำนวนงวดแล้ว").contains("ทดสอบ");
    }

    // ══════════════════════════════════════════════════════════
    // การ์ดต้อนรับ — ปุ่มผ่อนบอลลูนปิดไว้ระหว่างปรับปรุง (เหลือแต่จำนำ iCloud)
    // ══════════════════════════════════════════════════════════

    @Test
    void welcomeCardShowsOnlyTheIcloudButtonWhileBalloonIsClosed() throws Exception {
        lineAccepts();

        service.sendWelcomeCard("U1");

        String json = pushedFlexJson();
        com.fasterxml.jackson.databind.JsonNode buttons = new ObjectMapper().readTree(json).at("/footer/contents");
        assertThat(buttons).hasSize(1);
        assertThat(buttons.get(0).at("/action/label").asText()).isEqualTo("🔒 จำนำ iCloud");
        assertThat(buttons.get(0).at("/action/text").asText()).isEqualTo("สนใจจำนำ iCloud");
        assertThat(json).doesNotContain("ผ่อนบอลลูน");
    }

    @Test
    void welcomeCardGetsTheBalloonButtonBackWhenTheSwitchIsOn() throws Exception {
        ReflectionTestUtils.setField(service, "welcomeBalloonButtonEnabled", true);
        service.initTemplates();
        lineAccepts();

        service.sendWelcomeCard("U1");

        com.fasterxml.jackson.databind.JsonNode buttons = new ObjectMapper().readTree(pushedFlexJson()).at("/footer/contents");
        assertThat(buttons).extracting(b -> b.at("/action/text").asText())
                .containsExactly("สนใจผ่อนบอลลูน", "สนใจจำนำ iCloud");
    }

    @Test
    void welcomeFallbackTextOnlyMentionsIcloudWhileBalloonIsClosed() {
        // การ์ดส่งไม่ผ่าน → ส่งข้อความธรรมดาแทน ต้องไม่ชวนลูกค้าเข้าบอลลูนเช่นกัน
        lineRejectsWithMonthlyLimit();

        service.sendWelcomeCard("U1");

        ArgumentCaptor<PushMessageRequest> requests = ArgumentCaptor.forClass(PushMessageRequest.class);
        verify(client, times(2)).pushMessage(any(), requests.capture());
        String fallback = ((TextMessage) requests.getAllValues().get(1).messages().get(0)).text();
        assertThat(fallback).contains("'จำนำ iCloud'").doesNotContain("ผ่อนบอลลูน");
    }

    private String pushedFlexJson() throws Exception {
        ArgumentCaptor<PushMessageRequest> request = ArgumentCaptor.forClass(PushMessageRequest.class);
        verify(client).pushMessage(any(), request.capture());
        com.linecorp.bot.messaging.model.FlexMessage card =
                (com.linecorp.bot.messaging.model.FlexMessage) request.getValue().messages().get(0);
        return new ObjectMapper().writeValueAsString(card.contents());
    }

    @Test
    void lineErrorIsDescribedWithStatusAndReason() {
        ExecutionException wrapped = new ExecutionException(monthlyLimitError());

        assertThat(LineApiErrors.describe(wrapped))
                .startsWith("HTTP 429 You have reached your monthly limit.");
    }

    @SuppressWarnings("unchecked")
    private void lineAccepts() {
        when(client.pushMessage(any(UUID.class), any(PushMessageRequest.class)))
                .thenReturn(CompletableFuture.completedFuture(Mockito.mock(Result.class)));
    }

    private void lineRejectsWithMonthlyLimit() {
        CompletableFuture<Result<PushMessageResponse>> failed = CompletableFuture.failedFuture(monthlyLimitError());
        when(client.pushMessage(any(UUID.class), any(PushMessageRequest.class))).thenReturn(failed);
    }

    private static MessagingApiClientException monthlyLimitError() {
        Response response = new Response.Builder()
                .request(new Request.Builder().url("https://api.line.me/v2/bot/message/push").build())
                .protocol(Protocol.HTTP_1_1)
                .code(429)
                .message("Too Many Requests")
                .body(ResponseBody.create("{\"message\":\"You have reached your monthly limit.\"}",
                        MediaType.get("application/json")))
                .build();
        return new MessagingApiClientException(response, "You have reached your monthly limit.", List.of(), List.of());
    }
}
