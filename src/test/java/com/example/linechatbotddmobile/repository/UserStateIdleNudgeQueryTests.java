package com.example.linechatbotddmobile.repository;

import com.example.linechatbotddmobile.entity.UserState;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;

import java.time.LocalDateTime;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * รันกับฐานข้อมูลจริง (H2) และ "นอก transaction" เหมือนที่ ChatFlowManager / scheduler เรียกใช้
 * — ตรวจ JPQL ของข้อความแอดมินโชคว่าคัดลูกค้าถูกคน และ UPDATE เวลาได้โดยไม่ต้องมี transaction ครอบ
 */
@SpringBootTest
class UserStateIdleNudgeQueryTests {

    private static final List<String> PAUSED = List.of("ADMIN_MODE", "ADMIN_PHOTO_CHECK", "REJECTED");

    @Autowired
    private UserStateRepository repository;

    @AfterEach
    void cleanUp() {
        repository.deleteAll(repository.findAll().stream()
                .filter(s -> s.getLineUserId() != null && s.getLineUserId().startsWith("U-nudge-"))
                .toList());
    }

    @Test
    void picksOnlySilentBotHandledCustomersInsideTheWindowWhoNeverGotTheMessage() {
        LocalDateTime now = LocalDateTime.now();
        save("U-nudge-due-flow", "STEP_4_AGE", now.minusMinutes(25), false);
        save("U-nudge-due-ai-chat", null, now.minusMinutes(25), null);        // คุยกับ AI ทั่วไป + ข้อมูลเก่าที่ flag เป็น NULL
        save("U-nudge-too-recent", "STEP_4_AGE", now.minusMinutes(5), false);
        save("U-nudge-too-old", "STEP_4_AGE", now.minusHours(30), false);
        save("U-nudge-already-sent", "STEP_4_AGE", now.minusMinutes(25), true);
        save("U-nudge-admin", "ADMIN_MODE", now.minusMinutes(25), false);
        save("U-nudge-photo-check", "ADMIN_PHOTO_CHECK", now.minusMinutes(25), false);
        save("U-nudge-rejected", "REJECTED", now.minusMinutes(25), false);
        save("U-nudge-never-chatted", "STEP_1_INFO", null, false);          // ยังไม่เคยทักมา / ข้อมูลก่อนมีฟีเจอร์นี้

        List<String> due = repository.findDueIdleNudges(now.minusMinutes(20), now.minusHours(24), PAUSED).stream()
                .map(UserState::getLineUserId)
                .filter(id -> id.startsWith("U-nudge-"))
                .toList();

        assertThat(due).containsExactlyInAnyOrder("U-nudge-due-flow", "U-nudge-due-ai-chat");
    }

    @Test
    void touchUpdatesOnlyTheInteractionTimeOutsideATransaction() {
        UserState saved = save("U-nudge-touch", "STEP_6_FACEID", null, true);
        LocalDateTime at = LocalDateTime.now().withNano(0);

        int updated = repository.touchLastInteraction("U-nudge-touch", at);

        assertThat(updated).isEqualTo(1);
        UserState reloaded = repository.findById(saved.getId()).orElseThrow();
        assertThat(reloaded.getLastInteractionAt()).isEqualTo(at);
        assertThat(reloaded.getCurrentState()).isEqualTo("STEP_6_FACEID"); // ไม่แตะคอลัมน์อื่น
        assertThat(reloaded.getIdleNudgeSent()).isTrue();
    }

    private UserState save(String userId, String currentState, LocalDateTime lastInteractionAt, Boolean sent) {
        UserState state = new UserState();
        state.setLineUserId(userId);
        state.setCurrentState(currentState);
        state.setLastInteractionAt(lastInteractionAt);
        state.setIdleNudgeSent(sent);
        return repository.save(state);
    }
}
