package com.example.linechatbotddmobile.entity;

import jakarta.persistence.*;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.time.LocalDateTime;

@Entity
@Table(name = "user_states", indexes = {
        @Index(name = "idx_user_state_idle_nudge", columnList = "last_interaction_at, idle_nudge_sent")
})
@Data // สร้าง Getter/Setter ให้อัตโนมัติด้วย Lombok
@NoArgsConstructor // สร้าง Default Constructor
@AllArgsConstructor // สร้าง Constructor แบบรับค่าทุกฟิลด์
@Builder // ช่วยให้สร้าง Object ง่ายขึ้น
public class UserState {
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    private String lineUserId;
    private String serviceName; // เก็บชื่อบริการ เช่น "รีบอลลูน"
    private String currentState; // เก็บ State ปัจจุบัน เช่น "STEP_1_INFO"
    private String previousState;
    @Column(name = "capacity")
    private String capacity;

    @Column(columnDefinition = "TEXT")
    private String lastUserMessage; // 🧠 ความจำ: ข้อความก่อนหน้า

    private String deviceModel;
    private String fullName;

    @Column(name = "province")
    private String province;

    // อายุลูกค้า — flow จำนำ iCloud ถาม รุ่น/ความจุ/จังหวัด/อายุ พร้อมกันในข้อความเดียว
    // ลูกค้าอาจตอบแยกหลายข้อความ จึงต้องจำค่าที่ได้แล้วไว้ระหว่างรอข้อที่ยังขาด
    @Column(name = "age")
    private Integer age;

    @Column(name = "retry_count")
    @Builder.Default
    private Integer retryCount = 0; // กำหนดค่าเริ่มต้นเป็น 0

    // 💛 ข้อความ "แอดมินโชค" เมื่อลูกค้าเงียบ 20 นาที (CustomerIdleNudgeScheduler)
    // เวลาที่ลูกค้าส่งข้อความล่าสุดแล้วบอทรับไปจัดการ (เวลาไทย) — ตั้งผ่าน UserStateRepository.touchLastInteraction เท่านั้น
    @Column(name = "last_interaction_at")
    private LocalDateTime lastInteractionAt;

    // ส่งข้อความแอดมินโชคไปแล้วหรือยัง — ส่งได้ครั้งเดียวต่อ 1 แชท (คงค่าไว้แม้ลูกค้าพิมพ์ "เริ่มใหม่")
    @Column(name = "idle_nudge_sent")
    @Builder.Default
    private Boolean idleNudgeSent = false;
}
