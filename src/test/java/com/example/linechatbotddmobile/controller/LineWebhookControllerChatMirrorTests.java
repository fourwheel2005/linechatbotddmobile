package com.example.linechatbotddmobile.controller;

import com.example.linechatbotddmobile.repository.UserStateRepository;
import com.example.linechatbotddmobile.service.line.ChatFlowManager;
import com.example.linechatbotddmobile.service.line.ChatMirror;
import com.example.linechatbotddmobile.service.line.LineMessageService;
import com.example.linechatbotddmobile.service.line.LineProfileService;
import com.example.linechatbotddmobile.service.line.UserConversationLockService;
import com.example.linechatbotddmobile.service.line.UserStateService;
import com.example.linechatbotddmobile.service.line.WebhookIdempotencyService;
import com.linecorp.bot.client.base.Result;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.linecorp.bot.messaging.client.MessagingApiClient;
import com.linecorp.bot.messaging.model.Message;
import com.linecorp.bot.messaging.model.ReplyMessageRequest;
import com.linecorp.bot.messaging.model.TextMessage;
import com.linecorp.bot.webhook.model.Event;
import com.linecorp.bot.webhook.model.JoinEvent;
import com.linecorp.bot.webhook.model.MessageEvent;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.mockito.Mockito;

import java.util.List;
import java.util.concurrent.CompletableFuture;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.after;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.timeout;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

/**
 * คำตอบที่บอทส่งให้ลูกค้าด้วย reply token → ส่งสำเนาให้ระบบแชท ({@link ChatMirror}) พร้อม userId ของลูกค้า
 * คำตอบในกลุ่มแอดมิน และคำตอบที่ LINE ไม่รับ = ไม่มีสำเนา
 */
class LineWebhookControllerChatMirrorTests {

    private static final String CUSTOMER = "U4af4980629abcdef0123456789abcdef";

    private MessagingApiClient client;
    private ChatFlowManager chatFlowManager;
    private ChatMirror mirror;
    private LineWebhookController controller;

    @BeforeEach
    void setUp() {
        client = Mockito.mock(MessagingApiClient.class);
        chatFlowManager = Mockito.mock(ChatFlowManager.class);
        mirror = Mockito.mock(ChatMirror.class);
        WebhookIdempotencyService idempotency = Mockito.mock(WebhookIdempotencyService.class);
        when(idempotency.markAsProcessed(any())).thenReturn(true);
        controller = new LineWebhookController(
                chatFlowManager,
                client,
                Mockito.mock(UserStateRepository.class),
                Mockito.mock(LineMessageService.class),
                Mockito.mock(LineProfileService.class),
                idempotency,
                Mockito.mock(UserStateService.class),
                new UserConversationLockService(),
                com.example.linechatbotddmobile.config.BotProfile.legacy());
        controller.setChatMirror(mirror);
    }

    @AfterEach
    void tearDown() {
        controller.shutdownExecutors();
    }

    private void lineAcceptsReplies() {
        when(client.replyMessage(any(ReplyMessageRequest.class)))
                .thenReturn(CompletableFuture.completedFuture(Mockito.mock(Result.class)));
    }

    private void lineRejectsReplies() {
        when(client.replyMessage(any(ReplyMessageRequest.class)))
                .thenReturn(CompletableFuture.failedFuture(new IllegalStateException("Invalid reply token")));
    }

    /** แปลง JSON ของ webhook เป็น event ด้วยตัวแปลงของ LINE SDK เอง (อยู่ใน classpath ตอนรัน ไม่ใช่ตอนคอมไพล์) */
    private static Event event(String json) throws Exception {
        ObjectMapper sdk = (ObjectMapper) Class.forName("com.linecorp.bot.jackson.ModelObjectMapper")
                .getMethod("createNewObjectMapper").invoke(null);
        return sdk.readValue(json, Event.class);
    }

    private static MessageEvent fromCustomer(String replyToken, String message) throws Exception {
        return (MessageEvent) event("{\"type\":\"message\",\"mode\":\"active\",\"timestamp\":1765200000000,"
                + "\"webhookEventId\":\"01HZZZZZZZZZZZZZZZZZZZZZZZ\",\"deliveryContext\":{\"isRedelivery\":false},"
                + "\"replyToken\":\"" + replyToken + "\",\"source\":{\"type\":\"user\",\"userId\":\"" + CUSTOMER + "\"},"
                + "\"message\":" + message + "}");
    }

    @SuppressWarnings("unchecked")
    private List<Message> copiedReply(String replyToken) {
        ArgumentCaptor<List<Message>> messages = ArgumentCaptor.forClass(List.class);
        verify(mirror, timeout(3000)).replied(eq(CUSTOMER), eq(replyToken), messages.capture());
        return messages.getValue();
    }

    @Test
    void answerFromTheFlow_isCopied_withTheCustomerAndTheReplyToken() throws Exception {
        lineAcceptsReplies();
        when(chatFlowManager.handleTextMessage(CUSTOMER, "สนใจผ่อนครับ")).thenReturn("สวัสดีครับ รบกวนแจ้งรุ่นเครื่องครับ");

        controller.handleMessageEvent(fromCustomer("rt-1",
                "{\"type\":\"text\",\"id\":\"1\",\"quoteToken\":\"q\",\"text\":\"สนใจผ่อนครับ\"}"));

        assertThat(copiedReply("rt-1")).extracting(m -> ((TextMessage) m).text())
                .containsExactly("สวัสดีครับ รบกวนแจ้งรุ่นเครื่องครับ");
    }

    @Test
    void fixedAnswer_toASticker_isCopied() throws Exception {
        lineAcceptsReplies();

        controller.handleMessageEvent(fromCustomer("rt-2",
                "{\"type\":\"sticker\",\"id\":\"1\",\"quoteToken\":\"q\",\"packageId\":\"446\",\"stickerId\":\"1988\","
                        + "\"stickerResourceType\":\"STATIC\"}"));

        assertThat(copiedReply("rt-2")).singleElement().isInstanceOf(TextMessage.class);
    }

    @Test
    void fixedAnswer_toAVoiceMessage_isCopied() throws Exception {
        lineAcceptsReplies();

        controller.handleMessageEvent(fromCustomer("rt-4",
                "{\"type\":\"audio\",\"id\":\"1\",\"contentProvider\":{\"type\":\"line\"},\"duration\":1000}"));

        assertThat(copiedReply("rt-4")).singleElement().isInstanceOf(TextMessage.class);
    }

    @Test
    void answerToALocation_isCopied() throws Exception {
        lineAcceptsReplies();
        when(chatFlowManager.handleTextMessage(eq(CUSTOMER), anyString())).thenReturn("รับพิกัดแล้วครับ");

        controller.handleMessageEvent(fromCustomer("rt-5",
                "{\"type\":\"location\",\"id\":\"1\",\"title\":\"บ้าน\",\"address\":\"กรุงเทพฯ\",\"latitude\":13.7,\"longitude\":100.5}"));

        assertThat(copiedReply("rt-5")).extracting(m -> ((TextMessage) m).text()).containsExactly("รับพิกัดแล้วครับ");
    }

    @Test
    void apology_whenTheFlowBreaks_isCopied() throws Exception {
        lineAcceptsReplies();
        when(chatFlowManager.handleTextMessage(anyString(), anyString())).thenThrow(new IllegalStateException("flow broke"));

        controller.handleMessageEvent(fromCustomer("rt-6",
                "{\"type\":\"text\",\"id\":\"1\",\"quoteToken\":\"q\",\"text\":\"สนใจผ่อนครับ\"}"));

        assertThat(copiedReply("rt-6")).singleElement().isInstanceOf(TextMessage.class);
    }

    /** รูปจากลูกค้า: บอทรอรวมรูป ~3 วินาทีก่อนตอบ */
    @Test
    @SuppressWarnings("unchecked")
    void answerToPictures_isCopied() throws Exception {
        lineAcceptsReplies();
        when(chatFlowManager.handleTextMessage(CUSTOMER, "[รูปภาพ]")).thenReturn("ได้รับรูปแล้วครับ");

        controller.handleMessageEvent(fromCustomer("rt-7",
                "{\"type\":\"image\",\"id\":\"1\",\"quoteToken\":\"q\",\"contentProvider\":{\"type\":\"line\"}}"));

        ArgumentCaptor<List<Message>> messages = ArgumentCaptor.forClass(List.class);
        verify(mirror, timeout(8000)).replied(eq(CUSTOMER), eq("rt-7"), messages.capture());
        assertThat(messages.getValue()).extracting(m -> ((TextMessage) m).text()).containsExactly("ได้รับรูปแล้วครับ");
    }

    @Test
    void answerLineRefuses_isNotCopied() throws Exception {
        lineRejectsReplies();
        when(chatFlowManager.handleTextMessage(anyString(), anyString())).thenReturn("คำตอบ");

        controller.handleMessageEvent(fromCustomer("rt-3",
                "{\"type\":\"text\",\"id\":\"1\",\"quoteToken\":\"q\",\"text\":\"สนใจผ่อนครับ\"}"));

        verify(client, timeout(3000)).replyMessage(any(ReplyMessageRequest.class));
        verify(mirror, after(300).never()).replied(any(), any(), any());
    }

    @Test
    void answerInAnAdminGroup_isNotCopied() throws Exception {
        lineAcceptsReplies();
        JoinEvent joined = (JoinEvent) event("{\"type\":\"join\",\"mode\":\"active\",\"timestamp\":1765200000000,"
                + "\"webhookEventId\":\"01HZZZZZZZZZZZZZZZZZZZZZZY\",\"deliveryContext\":{\"isRedelivery\":false},"
                + "\"replyToken\":\"rt-group\",\"source\":{\"type\":\"group\",\"groupId\":\"C4af4980629abcdef0123456789abcdef\"}}");

        controller.handleJoinEvent(joined);

        verify(client).replyMessage(any(ReplyMessageRequest.class));
        verifyNoInteractions(mirror);
    }
}
