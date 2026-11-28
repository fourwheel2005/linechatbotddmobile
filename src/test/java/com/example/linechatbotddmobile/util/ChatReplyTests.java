package com.example.linechatbotddmobile.util;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

class ChatReplyTests {

    @Test
    void plainTextStaysOneBubble() {
        assertThat(ChatReply.split("สวัสดีครับ\n\nบรรทัดสอง")).containsExactly("สวัสดีครับ\n\nบรรทัดสอง");
    }

    @Test
    void bubblesRoundTripAndTheMarkerNeverReachesTheCustomer() {
        String reply = ChatReply.bubbles("ก้อนแรก", "ก้อนสอง");

        assertThat(ChatReply.split(reply)).containsExactly("ก้อนแรก", "ก้อนสอง")
                .noneMatch(bubble -> bubble.contains("BUBBLE_BREAK"));
    }

    @Test
    void moreThanFiveBubblesAreMergedIntoTheLastOneInsteadOfDropped() {
        String reply = ChatReply.bubbles("1", "2", "3", "4", "5", "6");

        assertThat(ChatReply.split(reply)).containsExactly("1", "2", "3", "4", "5\n\n6");
    }

    @Test
    void nullAndBlankBubblesAreIgnored() {
        assertThat(ChatReply.split(null)).isEmpty();
        assertThat(ChatReply.split(ChatReply.bubbles("ก้อนเดียว", " "))).containsExactly("ก้อนเดียว");
    }
}
