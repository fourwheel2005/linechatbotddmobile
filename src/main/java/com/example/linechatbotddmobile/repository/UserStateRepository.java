package com.example.linechatbotddmobile.repository;

import com.example.linechatbotddmobile.entity.UserState;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Optional;

public interface UserStateRepository extends JpaRepository<UserState, Long> {
    Optional<UserState> findByLineUserId(String lineUserId);

    /**
     * บันทึกเวลาที่ลูกค้าคุยล่าสุด — ใช้ UPDATE ตรงคอลัมน์เดียว ไม่ save ทั้ง entity
     * กัน object ที่ถืออยู่ (อาจเก่ากว่าใน DB) ไปทับ state ที่ flow เพิ่งบันทึก
     */
    @Modifying
    @Transactional
    @Query("update UserState u set u.lastInteractionAt = :at where u.lineUserId = :lineUserId")
    int touchLastInteraction(@Param("lineUserId") String lineUserId, @Param("at") LocalDateTime at);

    /**
     * ลูกค้าที่เงียบไปในช่วง [oldest, cutoff] ยังไม่เคยได้ข้อความแอดมินโชค
     * และเคสไม่ได้อยู่ในมือแอดมิน (pausedStates) — state ว่าง (คุยกับ AI ทั่วไป) นับด้วย
     */
    @Query("""
            select u from UserState u
            where u.lastInteractionAt is not null
              and u.lastInteractionAt <= :cutoff
              and u.lastInteractionAt >= :oldest
              and coalesce(u.idleNudgeSent, false) = false
              and (u.currentState is null or u.currentState not in :pausedStates)
            """)
    List<UserState> findDueIdleNudges(@Param("cutoff") LocalDateTime cutoff,
                                      @Param("oldest") LocalDateTime oldest,
                                      @Param("pausedStates") List<String> pausedStates);
}
