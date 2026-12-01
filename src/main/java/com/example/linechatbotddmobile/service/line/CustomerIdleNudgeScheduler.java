package com.example.linechatbotddmobile.service.line;

import com.example.linechatbotddmobile.entity.UserState;
import com.example.linechatbotddmobile.repository.UserStateRepository;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import net.javacrumbs.shedlock.spring.annotation.SchedulerLock;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;

import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.List;

/**
 * 💛 ข้อความ "แอดมินโชค" — ลูกค้าทักมา บอทตอบแล้ว แต่ลูกค้าเงียบไป 20 นาที → ส่งข้อความนี้ 1 ครั้ง
 *
 * กติกาจากทางร้าน:
 *   - ส่ง "ครั้งเดียวต่อ 1 แชท" — ถ้าลูกค้าหายไปอีกก็ไม่ส่งซ้ำ (idleNudgeSent คงค่าแม้ลูกค้าพิมพ์ "เริ่มใหม่")
 *   - นับเฉพาะตอนบอทเป็นคนดูแล (ถาม flow / ตอบคำถามทั่วไป / ขอรูป) — เคสที่อยู่ในมือแอดมิน
 *     (ADMIN_MODE / ADMIN_PHOTO_CHECK / REJECTED) ไม่ส่ง กันข้อความเด้งกลางแชทที่แอดมินคุยเองอยู่
 *   - เป็นข้อความตามลูกค้าเงียบ "ตัวเดียว" ของระบบ (ข้อความเตือน 10 นาทีเดิมถูกถอดออกแล้วตามที่ร้านกำหนด)
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class CustomerIdleNudgeScheduler {

    static final String IDLE_NUDGE_MESSAGE =
            "ลูกค้าครับ😊ผมแอดมินโชค รับหน้าที่ดูแลลูกค้า ดูแลพาทำทุกขั้นตอน👉🏻จนรับยอดโอนนะครับ\n"
                    + "\n"
                    + "💛ทุกขั้นตอน..หากลูกค้ามีตรงไหนสงสัย ถามผมได้ตลอดเลยนะครับ🙇ถามละเอียดได้เลย ยินดีมากๆครับ";

    static final long IDLE_THRESHOLD_MINUTES = 20L;

    // ไม่ส่งให้ลูกค้าที่เงียบไปนานเกินนี้ — กันระบบหยุดไปนานแล้วกลับมาไล่ส่งข้อความย้อนหลังรวดเดียว
    static final long MAX_IDLE_HOURS = 24L;

    static final List<String> PAUSED_STATES = List.of("ADMIN_MODE", "ADMIN_PHOTO_CHECK", "REJECTED");

    private static final ZoneId BANGKOK_ZONE = ZoneId.of("Asia/Bangkok");
    private static final long SCHEDULER_INTERVAL_MS = 60_000L;

    private final UserStateRepository userStateRepository;
    private final LineMessageService lineMessageService;
    private final UserConversationLockService conversationLockService;

    // ไม่ใส่ @Transactional — ภายใน loop มีการเรียก LINE push API (blocking I/O)
    @Scheduled(fixedDelay = SCHEDULER_INTERVAL_MS)
    @SchedulerLock(name = "idleNudge", lockAtLeastFor = "PT30S", lockAtMostFor = "PT2M")
    public void sendIdleNudgeToSilentCustomers() {
        LocalDateTime now = LocalDateTime.now(BANGKOK_ZONE);
        LocalDateTime cutoff = now.minusMinutes(IDLE_THRESHOLD_MINUTES);
        LocalDateTime oldest = now.minusHours(MAX_IDLE_HOURS);

        for (UserState candidate : userStateRepository.findDueIdleNudges(cutoff, oldest, PAUSED_STATES)) {
            String userId = candidate.getLineUserId();
            if (userId == null || userId.isBlank()) continue;
            boolean pushFailed = conversationLockService.callLocked(userId, () -> sendIfStillDue(userId, cutoff, oldest));
            if (pushFailed) {
                // LINE ไม่รับ push (ส่วนใหญ่คือโควตาข้อความของเดือนหมด) → คนถัดไปก็ไม่ผ่านเหมือนกัน
                // หยุดรอบนี้ไว้ก่อน ไม่ยิงซ้ำทุกคนทุกนาที รอบหน้า (1 นาที) ค่อยลองใหม่
                log.warn("💛 หยุดส่งข้อความแอดมินโชครอบนี้ เพราะ LINE ไม่รับ push — จะลองใหม่รอบถัดไป");
                return;
            }
        }
    }

    /** เช็คซ้ำภายใต้ lock ของลูกค้า — ระหว่างรอคิว ลูกค้าอาจพิมพ์เข้ามา หรือแอดมินรับเคสไปแล้ว */
    /** @return true ถ้า LINE ไม่รับ push (ไม่ mark ว่าส่งแล้ว รอบหน้าจะลองใหม่) */
    private boolean sendIfStillDue(String userId, LocalDateTime cutoff, LocalDateTime oldest) {
        UserState current = userStateRepository.findByLineUserId(userId).orElse(null);
        if (!isStillDue(current, cutoff, oldest)) return false;
        if (!lineMessageService.trySendTextMessage(userId, IDLE_NUDGE_MESSAGE)) return true;

        current.setIdleNudgeSent(true);
        userStateRepository.save(current);
        log.info("💛 ส่งข้อความแอดมินโชคหลังลูกค้าเงียบเกิน {} นาที: userId={}, state={}",
                IDLE_THRESHOLD_MINUTES, userId, current.getCurrentState());
        return false;
    }

    private boolean isStillDue(UserState state, LocalDateTime cutoff, LocalDateTime oldest) {
        return state != null
                && !Boolean.TRUE.equals(state.getIdleNudgeSent())
                && state.getLastInteractionAt() != null
                && !state.getLastInteractionAt().isAfter(cutoff)
                && !state.getLastInteractionAt().isBefore(oldest)
                && (state.getCurrentState() == null || !PAUSED_STATES.contains(state.getCurrentState()));
    }
}
