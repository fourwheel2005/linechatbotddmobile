# Coder Process Log

บันทึกการแก้ไฟล์ + decision ตาม `coder.md` ข้อ 11.2 และ 12.7.7
เรียงจากใหม่ไปเก่า

---

## 2026-12-05 — งวดถัดไปในสรุปยอดบอลลูนแสดงวันที่ด้วย ("5 มกราคม 70")

- ผู้ใช้ขอ: วันเดียวกับที่ลูกค้าทักมา ของเดือนถัดไป · ใช้วันที่ลูกค้าเลือกจำนวนเดือน (ตอนส่งสรุปยอด) เวลาไทย
- `nextInstallmentMonth` → `nextInstallmentDate`: "วัน ชื่อเดือนไทย พ.ศ.2หลัก" · เดือนถัดไปไม่มีวันนั้น = วันสุดท้ายของเดือน (LocalDate.plusMonths)
- ทั้งสอง OA · ส่วนอื่นของข้อความ/การ์ดแอดมินไม่เปลี่ยน

---

## 2026-12-05 — สรุปยอดผ่อนบอลลูนให้ลูกค้าเป็นแบบใหม่ (ทั้งสอง OA)

- ผู้ใช้ยืนยัน: ใช้ทั้งร้านทันใจและไอโฟนแลกเงิน · รับยอด = ยอดรับซื้อ · ชำระ = เดือนที่เลือก · งวดแรกจะถูกหัก = ค่างวด
  · ยอดที่ได้รับ = ยอดรับซื้อ − ค่างวดแรก · งวดถัดไป = เดือนถัดจากวันที่ลูกค้าเลือก (เวลาไทย) ชื่อเดือนไทย + พ.ศ. 2 หลัก
- `BalloonFlowService.customerSummary(...)` + `nextInstallmentMonth(LocalDate)` · ข้อความตามตัวอย่างตรงตัว (รวมช่องว่างหลัง "นะครับ " และ 8 ช่องหลัง "งวดถัดไป")
- ไม่ต่อท้ายด้วย getWaitMessage แล้ว (ข้อความจบด้วยคำถามตามแบบ) · state ยังเป็น ADMIN_MODE เหมือนเดิม
- การ์ดแอดมิน (sendSuccessCard) ไม่เปลี่ยน
- formatBaht → static

---

## 2026-12-05 — OA ไอโฟนแลกเงิน: ข้อความเปิดการ์ดจากปุ่มบนเว็บที่มีบรรทัด fbclid ยังเปิดการ์ดได้

- เว็บหน้า /trade-in เปลี่ยนเป็นปุ่ม oaMessage ไป @666uohul พร้อมข้อความ "ไอโฟนแลกเงิน\n"
- แอป Facebook แปะ `&fbclid=…` ท้ายลิงก์ → ข้อความกลายเป็น "ไอโฟนแลกเงิน\n&fbclid=…" → เดิมไม่ตรงคำเปิดการ์ด ไปตอบโดย AI
- `BotProfile.isWelcomeMenuTrigger`: เฉพาะ exchange ตัดบรรทัด `^[?&]?fbclid=\S*$` ก่อนเทียบ · default ไม่เปลี่ยน (ยังต้องตรงตัว)
- `docs/exchange-oa.md`: เพิ่มหมายเหตุปุ่มบนเว็บ

---

## 2026-12-05 — ไอโฟนแลกเงินขอรูปรอบเครื่อง 7 รูป (ร้านทันใจ 4-5 รูปเหมือนเดิม)

- `BalloonFlowService.devicePhotoCount()`: exchange = "7" / default = "4-5"
- ใช้ 3 จุด: ข้อความขอรูป (STEP_8) · ข้อความตอนได้รับรูปทีละรูป (STEP_9_SETTINGS_PHOTO) · ข้อความบนการ์ดแอดมินตรวจรูป
- ร้านทันใจ: diff กับ commit ก่อนหน้าหลังแทน 4-5 = เหมือนเดิม (มีแค่เมธอดใหม่) · ไม่แตะ "(หน้า-หลัง-ข้าง)"
- `docs/exchange-oa.md`: เพิ่มแถวจำนวนรูป

---

## 2026-12-05 — รูปคู่มือของ OA ไอโฟนแลกเงิน (แยกจากร้านทันใจ)

- อัปรูป 3 รูปจากผู้ใช้ขึ้นรีโป `fourwheel2005/image` (commit 27f5748) โฟลเดอร์ `exchange/`:
  `device-photo-7-angles.jpg` (S__19144717) · `mirror-photo-guide.jpg` (S__19144718) · `spec-screenshot-guide.jpg` (S__19144719)
- `BalloonFlowService`: STEP_8 (รูปรอบเครื่อง + หน้ากระจก) และ STEP_9_APPROVED_PHOTO (แคปสเปค) เลือก URL ตาม `botProfile.isExchange()`
  · ร้านทันใจใช้ URL เดิมทุกตัว · ใช้ jsDelivr เหมือนเดิม (ไม่ใช้ raw.githubusercontent เพราะ 429)
- ไม่ได้แก้ข้อความ "ถ่ายรูปรอบเครื่อง 4-5 รูป" (ผู้ใช้ขอเปลี่ยนเฉพาะรูป) — รูปใหม่สอน 7 มุม แจ้งผู้ใช้แล้ว
- `docs/exchange-oa.md`: เพิ่มชื่อบอท + รูปคู่มือในตารางความต่าง

---

## 2026-12-05 — ชื่อบอทแยกตาม OA: ร้านทันใจ = "น้องทันใจ" · ไอโฟนแลกเงิน = "น้องดีดี"

- แก้จาก commit cc44bb4 ที่เปลี่ยนชื่อทั้งสองบอท (ผู้ใช้ต้องการเปลี่ยนแค่ OA ไอโฟนแลกเงิน)
- `BotProfile.botName()`: default = "น้องทันใจ" / exchange = "น้องดีดี"
- system prompt ใช้ `{{BOT_NAME}}` → `AiChatService.applyProfile` แทนที่ตาม profile
- ข้อความใน `BalloonFlowService` / `LineWebhookController` ใช้ `botProfile.botName()` (27 จุดเดิม)
- ตรวจแล้ว: ร้านทันใจได้ข้อความเหมือนก่อนแก้ทุกตัวอักษร (diff กับ cb88ea9 หลังแทนชื่อ = เหมือนกัน ทั้ง prompt และ Java)
- ไม่เปลี่ยน "ร้านทันใจ" ใน prompt และคำเปิดการ์ด "ทันใจทันใช้"

---

## 2026-12-05 — OA "ไอโฟนแลกเงิน": โค้ดชุดเดียว 2 OA (BOT_PROFILE=exchange) + เลขกลุ่มแอดมินจาก .env

### โจทย์
ริชเมนูของอีก OA ยิงลิงก์มา OA ใหม่ "ไอโฟนแลกเงิน" → การ์ด Flex ปุ่ม "ไอโฟนแลกเงิน" → คัดกรองผ่อนบอลลูน
flow / เรทราคา / ข้อความ / ChatGPT / การ์ดอนุมัติ เหมือนเดิมทุกจุด · ไม่มีจำนำ iCloud · บอทร้านทันใจเดิมต้องเหมือนเดิม
token/secret ร้านใส่ .env บน cloud เอง · เชิญบอทเข้ากลุ่ม/พิมพ์ /groupid แล้วได้เลขกลุ่มไปใส่ .env

### ตัดสินใจ
deploy service ที่ 2 จาก repo เดียวกัน (ไม่ fork) — แก้ flow ที่เดียวได้ทั้งสองบอท · DB แยก (สถานะลูกค้าต่อ OA ไม่ปนกัน)
ไม่ทำ 1 service รับ 2 OA เพราะทุกจุดที่ส่งข้อความต้องรู้ว่าส่งผ่าน OA ไหน (เสี่ยงกระทบบอทเดิม)

### สิ่งที่ทำ
- config/BotProfile (ใหม่): BOT_PROFILE default|exchange (พิมพ์ผิด = ล้มตอน start) · ADMIN_MAIN_GROUP_ID / ADMIN_PANIC_GROUP_ID
  default ไม่ตั้ง = กลุ่มเดิมใน AdminGroup (บอทเดิมไม่ต้องตั้งอะไร) · exchange ไม่ตั้ง = ไม่มีกลุ่ม (ไม่ยืมกลุ่มร้านทันใจ — บอทอีก OA ไม่ได้อยู่ในนั้น) + log ERROR บอกวิธีหาเลข · panic ไม่ตั้ง = ใช้กลุ่มหลัก
  ข้อความเปิดการ์ดต้อนรับ: default "ทันใจทันใช้" / exchange "ไอโฟนแลกเงิน" + WELCOME_MENU_TRIGGERS
- AdminGroup.MAIN/PANIC ที่ฝังในโค้ด 4 ไฟล์ → BotProfile (Balloon/Icloud flow, ChatFlowManager, controller)
- ChatFlowManager: ปุ่ม "สนใจไอโฟนแลกเงิน" = เริ่มบอลลูนเหมือนปุ่ม "สนใจผ่อนบอลลูน" (รับแม้ ADMIN_MODE) · exchange: ปิดปุ่ม/คำขอจำนำ iCloud (ข้อความไหลตามทางปกติ "สนใจ…" = บอลลูน) · welcome trigger เป็น instance (จาก profile)
- controller: JoinEvent → reply เลขกลุ่ม + ชื่อตัวแปร .env (reply ฟรี) · /groupid ข้อความเดียวกัน + บอกถ้ากลุ่มนี้ตั้งไว้แล้ว · panic → panicGroupId
- LineMessageService: การ์ดต้อนรับ exchange (flex/welcome_card_exchange.json ปุ่มเดียว ไม่มีโลโก้ทันใจ) + fallback text ของ OA นั้น · กันการ์ดต้อนรับซ้ำต่อคน 30 วิ (ลูกค้าใหม่กดลิงก์ oaMessage = follow + ข้อความ "ไอโฟนแลกเงิน" แทบพร้อมกัน → การ์ดซ้อน) — มีผลกับบอทเดิมด้วย (follow + กดริชเมนูใน 30 วิ ได้การ์ดใบเดียว) · push ไม่มีผู้รับ (ยังไม่ตั้งกลุ่ม) = log ERROR ไม่ยิง LINE
- AiChatService: base-system-prompt บรรทัดบริการ → {{SERVICE_LIST}} · default ได้ข้อความเดิมทุกตัวอักษร (เทสต์ล็อก) · exchange: บอลลูนอย่างเดียว ห้ามแนะนำจำนำ iCloud
- application.yaml app.bot.profile / app.admin.* / app.welcome-card.extra-triggers · docs/exchange-oa.md (ขั้นตั้งค่า LINE Developers/OA Manager/env/เลขกลุ่ม/ลิงก์ริชเมนู)

### ไม่ได้แก้ (พบระหว่างทดสอบ)
Spring AI retry: OpenAI ตอบ 401 (key ผิด/หมดอายุ) ยัง retry ต่อเนื่อง (นับถึง 4+ ใน ~30 วิ) และถือ lock ของลูกค้าคนนั้น → ข้อความถัดไปของลูกค้าค้างหลายนาที · ของเดิม ไม่เกี่ยวกับงานนี้ (key จริงไม่เกิด) — ควรตั้ง spring.ai.retry ไม่ retry 4xx แยกงาน

## 2026-11-18 — เปลี่ยนตารางราคาเป็นเรท "ลูกค้าเก่า" (iphone_old_customer_installment_prices.csv)

### Requirement
ปรับราคาใน `getPriceForModel` ให้ตรงกับ CSV ใหม่ครบถ้วนทุกช่อง (ชื่อไฟล์/คอลัมน์ระบุว่าเป็นเรท "ลูกค้าเก่า")

### ผลการตรวจข้อมูล
- 26 รุ่น ชื่อรุ่นตรงกับคีย์ในโค้ดทุกตัว (แถวสุดท้ายเขียน "Duo" ถูกตามชื่อรุ่นจริงแล้ว)
- validate ผ่าน: งวดต่อเนื่อง, งวดยาวจ่ายต่อเดือนถูกกว่าเสมอ
- โครงสร้างงวดเหมือนชุดก่อนทุกรุ่น (นานสุด 15 เดือน; 13 mini / 13 / 13 Pro นานสุด 12)
- **21 จาก 26 รุ่นราคาสูงขึ้น** เทียบกับเรทลูกค้าใหม่ที่ deploy อยู่ (fd1ce65) — เท่าเดิม 5 รุ่น: 13 mini, 13, 13 Pro, 14, 17e

### Decision
**แทนที่ทั้งตาราง ตามคำสั่ง — ไม่ได้ทำสองเรท**
บอทยังไม่มีข้อมูลหรือคำถามที่ใช้แยกลูกค้าเก่า/ใหม่ การทำสองเรทต้องเพิ่มเงื่อนไขหรือขั้นตอนใน flow
ซึ่งเป็นการตัดสินใจทางธุรกิจ (ใครนับเป็นลูกค้าเก่า) และกระทบ business flow — จึงทำตามที่สั่งตรงตัว
และแจ้งเจ้าของร้านให้ยืนยันก่อน commit (ดูหัวข้อความเสี่ยง)

### ความเสี่ยงที่แจ้งไว้
- ลูกค้าใหม่ทุกคนจะได้เรทลูกค้าเก่า (สูงกว่า 21 รุ่น)
- รูปเรทในริชเมนู (`S__14270466.jpg`) เป็นเรท "ลูกค้าใหม่" → ถ้า deploy ชุดนี้ ราคาในรูปจะไม่ตรงกับที่บอทเสนอ

### การตรวจสอบ
- TDD: แก้เทสต์ก่อน (ค่า pin ทุกตัว generate จาก CSV) → ล้ม 10 เคส → แก้โค้ด → ผ่านทั้งหมด
- อ่านตารางจากโค้ดตรงๆ เทียบ CSV: ตรง 27/27 คีย์
- diff `processMessage` เทียบ HEAD: เหมือนเดิมทุกตัวอักษร (368 บรรทัด)
- ยิง response จริง: iPhone Duo → 21,000 / 12 เดือน งวดละ 4,190 ในการ์ดแอดมิน

---

## 2026-10-18 — อัปเดตเรทผ่อนบอลลูนเป็นชุดปัจจุบัน (iphone_new_customer_installment_prices.csv)

### Requirement
อัปเดตราคาใน `getPriceForModel` ให้ตรง CSV ใหม่ครบถ้วน โดยแถว "18 Duo" ในตารางร้านต้องเป็น iPhone Duo
ตามที่แก้ไปแล้ว — ห้ามกระทบ business flow

### ผลการตรวจข้อมูล
- CSV 26 รุ่น **ตรงกับรูปตารางที่ร้านส่งมาครบ 26/26** และผ่าน validate (งวดต่อเนื่อง, งวดยาวถูกกว่า)
- **24 จาก 26 รุ่นเปลี่ยนราคา** — เหลือ 13 mini / 13 ที่เท่าเดิม
- **งวด 18 / 21 / 24 เดือนถูกตัดออกทุกรุ่น** ผ่อนได้นานสุด 15 เดือน (13 mini / 13 / 13 Pro นานสุด 12)
- คอลัมน์ราคาใน CSV ชื่อ "ลูกค้าใหม่" (new_customer_thb) — บอทยังแสดงเป็น "ยอดรับซื้อ" เหมือนเดิม

### ไฟล์ที่แก้
| ไฟล์ | การเปลี่ยนแปลง |
|---|---|
| `BalloonFlowService.java` | แทนแถวในตารางราคาทั้งหมดด้วยค่าที่ generate จาก CSV + อัปเดตคอมเมนต์ที่อ้างราคาเก่า |
| `BalloonPriceTableTests.java` | ตารางอ้างอิงใหม่ (generate จาก CSV), เทสต์ห้ามมีงวดเกิน 15 เดือน, เคสลูกค้าได้ใบเสนอราคาเก่าแล้วตอบ "24" |

### Decision + เหตุผล
**1. แถว "18 Duo" ใน CSV → คีย์ `"duo", "18 duo"` เดิม** — ใช้ชื่อรุ่นจริง iPhone Duo ตามที่ canonical ไว้แล้ว
และยังรองรับลูกค้าที่ถูกบันทึกเป็น "18 Duo" ก่อนหน้า

**2. คง 18/21/24 ไว้ใน `INSTALLMENT_MONTHS`** — ตารางเป็นตัวกำหนดว่ารุ่นไหนมีงวดไหน
ถ้าร้านเปิดงวดยาวกลับมาก็แค่เติมตัวเลขในตาราง ไม่ต้องแก้ตรรกะ (`parseSelectedMonth` เทียบกับงวดที่รุ่นนั้นมีจริงอยู่แล้ว)

**3. ไม่แตะ `processMessage` เลย** — diff เทียบ HEAD เหมือนเดิมทุกตัวอักษร (368 บรรทัด)

### ผลกระทบกับลูกค้าที่คุยค้างอยู่ตอน deploy (ไม่ได้แก้ — เป็นธรรมชาติของการเปลี่ยนราคา)
ลูกค้าที่ได้ใบเสนอราคาเก่าไปแล้วแต่ยังไม่เลือกงวด:
- ตอบงวดที่ยังมี (เช่น 12) → การ์ดถึงแอดมินจะเป็น **ราคาใหม่** ซึ่งต่างจากที่ลูกค้าเห็นในใบเก่า
- ตอบงวดที่ตัดไปแล้ว (18/21/24) → บอทถามใหม่พร้อมตัวเลือกปัจจุบัน ไม่ปิดการขายด้วยงวดที่ยกเลิกแล้ว (มีเทสต์ล็อก)

### การตรวจสอบ
- TDD: แก้เทสต์ก่อน → ล้ม 13 เคส → แก้โค้ด → `./gradlew build` ผ่านทั้งหมด
- อ่านตารางจากโค้ดตรงๆ เทียบ CSV อีกรอบ (อิสระจาก fixture ในเทสต์): ตรงทุกช่อง
- ยิง response จริง: iPhone Duo ตั้งแต่แจ้งรุ่น → เสนอราคา 18,000 → เลือก 15 เดือน → การ์ดแอดมินงวดละ 2,990

---

## 2026-10-10 — เปลี่ยน "18 Duo" เป็นชื่อรุ่นจริง "iPhone Duo" + กันเสนอราคาต่ำกว่าจริงจากรุ่นย่อย

### Requirement
1. ชื่อรุ่นจริงคือ "iPhone Duo" (ไม่มีตัวเลข) ไม่ใช่ "18 Duo" — ปรับให้ถูก และเช็คว่ายังรับรุ่นได้
2. ข้อความปฏิเสธเป็นแบบ (ก): "เปิดรับ 13 - 18 Pro Max และ iPhone Duo"
3. แก้จุดเสี่ยงที่เจอรอบก่อน: รุ่นย่อยภาษาไทย / AI ตัดรุ่นย่อยทิ้ง → เสนอราคาต่ำกว่าจริง
4. ห้ามกระทบ business flow — มีผู้ใช้งานจริงจำนวนมาก

### ไฟล์ที่แก้
| ไฟล์ | การเปลี่ยนแปลง |
|---|---|
| `BalloonFlowService.java` | `resolveModel` (ตัดสินรุ่นจาก AI + ข้อความดิบ), ตัวเดารุ่นรู้จักคำไทย + Duo + คำนำหน้า iphone/ไอโฟน, `displayModelName`, ตารางราคา `"duo", "18 duo"` |
| `IphoneModelPolicy.java` | ข้อความปฏิเสธแบบ (ก) |
| `extractor-prompt.st` | Duo ไม่มีตัวเลข ห้ามเติม 18 + ตัวย่อไทย (โปร/โปรแม็กซ์/มินิ/แอร์/ดูโอ) |
| `base-system-prompt.st` | ระบุรุ่นที่รับ 13 mini → 18 Pro Max และ iPhone Duo |
| เทสต์ 3 ไฟล์ | +9 เคส (Duo ทุกรูปแบบ, ลูกค้าค้าง "18 Duo", คำไทย, AI ตอบแค่เลข, กัน false positive "โปรโมชั่น") |

### Decision + เหตุผล
**1. เก็บรุ่นเป็น "Duo" ชื่อเดียว (canonical) ตั้งแต่ STEP_2**
ลูกค้า/AI ส่งมาได้หลายแบบ: Duo, iPhone Duo, ไอโฟนดูโอ, ดูโอ, 18 Duo — ถ้าไม่รวมเป็นชื่อเดียว
บอทจะแสดงชื่อผิด และหาราคาไม่เจอในบางรูปแบบ

**2. คง `"18 duo"` เป็น alias ในตารางราคา + `displayModelName` ตอนเสนอราคา**
โค้ดชื่อ "18 Duo" deploy ไปแล้วตั้งแต่ aab0305 ลูกค้าที่คุยค้างอยู่ถูกบันทึกรุ่นไว้แล้ว
ถ้าตัดชื่อเก่าทิ้ง เคสพวกนี้จะหาราคาไม่เจอตอนแอดมินอนุมัติ — alias ทำให้ได้ราคาเดิม และหัวใบเสนอราคาแสดง "iPhone Duo" ถูกต้อง
> **Alternative ที่ปฏิเสธ:** migrate ข้อมูลใน DB — ต้องแตะ production data ระหว่างมีผู้ใช้งาน เสี่ยงกว่าและไม่จำเป็น

**3. AI ตอบแค่เลขรุ่น → ทับด้วยรุ่นย่อยเฉพาะเมื่อพิมพ์ "ติดหลังเลขรุ่นทันที"**
ใช้ `EXPLICIT_SUB_MODEL` แทนการหาคำทั้งข้อความ เพื่อไม่ให้ "15 มีโปรโมชั่นไหม" / "15 promotion"
ถูกตีเป็น 15 Pro (มีเทสต์ล็อกไว้) และถ้า AI ตอบรุ่นย่อยมาแล้ว (เช่น "15 Pro") จะเชื่อ AI ไม่ทับ

**4. ตัวเดารุ่น (ทางสำรองตอน AI ล่ม) ตัดคำนำหน้า iphone/ไอโฟน/ip ออกก่อน**
เดิมข้อความ "iphone 15 pro" ตอน AI ล่มจะโดนถามรุ่นซ้ำจนโยนแอดมิน ทั้งที่ระบุรุ่นมาชัดเจน

**5. "โปร" ภาษาไทยใช้ `โปร(?!โม)`** — กัน "โปรโมชั่น" ถูกนับเป็นรุ่น Pro ในทางสำรอง

### การตรวจสอบ
- TDD: เขียนเทสต์ก่อน → ล้ม 10 เคส → แก้โค้ด → `./gradlew build` 77 เทสต์ผ่านทั้งหมด
- diff `processMessage` เทียบ HEAD: ต่างแค่ 2 บรรทัด (เรียก `resolveModel` ใน STEP_2, `displayModelName` ใน STEP_5) — ลำดับ state 37 จุดเหมือนเดิม
- **Regression เทียบคู่:** ยิง 416 เคสเข้าโค้ด HEAD (git worktree) และโค้ดใหม่ด้วยเทสต์ตัวเดียวกัน
  — เหมือนเดิม 346 เคส (รวมทุกรุ่นตอน AI ตอบถูก, ใบเสนอราคา 25 รุ่น, ข้อความกวน, รุ่นที่ไม่รับ)
  — ต่าง 70 เคส ทั้งหมดเป็นจุดที่ตั้งใจแก้: AI ล่ม+พิมพ์ iphone นำหน้า (50), ข้อความปฏิเสธ (6), Duo (5), คำไทย (5), AI ตอบแค่เลข (2), ใบเสนอราคา Duo (2)

---

## 2026-09-25 — เพิ่ม iPhone 18 (4 รุ่น) เข้าตารางราคา

### Requirement
เพิ่ม 18 / 18 Pro / 18 Pro Max / 18 Duo ใน `getPriceForModel` ตามตารางที่ร้านส่งมา
และตรวจรุ่นเดิมว่าตรงตารางหรือไม่ — ห้ามกระทบ business flow เดิม

### ผลการตรวจข้อมูล
- ตารางใหม่ 26 รุ่น validate ผ่านทุกแถว (งวดต่อเนื่อง, งวดยาวจ่ายต่อเดือนถูกกว่าเสมอ)
- **รุ่นเดิม 22 รุ่นตรงกับโค้ดทุกช่องอยู่แล้ว (22/22)** — ไม่มีราคาเดิมที่ต้องแก้
- iPhone 18 ทั้ง 4 รุ่นเปิดครบ 8 งวด (6-24 เดือน)

### ไฟล์ที่แก้
| ไฟล์ | การเปลี่ยนแปลง |
|---|---|
| `BalloonFlowService.java` | +4 แถวในตารางราคา, `normalizeModelName` รู้จัก `duo`, ตัวเดารุ่นรู้จักเลข 18 + `Duo` |
| `extractor-prompt.st` | กฎ "ตอนถามรุ่น" ขยายช่วงเป็น 13-18 + ตัวอย่าง 18 Pro / 18 Duo |
| `BalloonPriceTableTests` / `BalloonFlowServiceTests` / `IphoneModelPolicyTests` | ตารางอ้างอิง 26 รุ่น + เคสชื่อรุ่นหลายรูปแบบของ 18 |

### Decision + เหตุผล
**1. ต้องแก้ 2 จุดนอกตารางราคา ไม่งั้นเพิ่มแค่ราคาจะใช้ไม่ได้จริง**
- `normalizeModelName` ไม่รู้จัก `duo` → ลูกค้า/AI ส่ง "18duo" มาจะหาราคาไม่เจอ
- ตัวเดารุ่นรับแค่ `^1[1-7]` → ตอน OpenAI ล่ม ลูกค้าพิมพ์ "18 Pro" จะถูกถามรุ่นซ้ำจนโยนเข้าแอดมิน

**2. ขยายช่วง 13-18 เฉพาะกฎ deviceModel — ไม่แตะกฎ age**
เลข 18 ชนกับอายุขั้นต่ำ (18-55 ปี) ถ้าขยายกฎ "ห้ามตีเลข 13-17 เป็นอายุ" ไปถึง 18
ลูกค้าอายุ 18 ที่ตอบสั้นๆ ว่า "18" ตอนถามอายุจะเสี่ยงถูก AI ตีเป็น 0
กฎ deviceModel ผูกกับบริบท "ข้อความก่อนหน้าคือคำถามรุ่น" อยู่แล้ว จึงขยายได้ปลอดภัย
ยืนยันด้วยการยิง response: STEP_5_REPAIR ตอบ "18" → "อายุ 18 ปี รับทราบครับ" ไป STEP_6 ตามปกติ

**3. `IphoneModelPolicy` ไม่ต้องแก้** — เทสต์ยืนยันว่า 18 ทุกรุ่นผ่านคัดกรองอยู่แล้ว

**4. ข้อความปฏิเสธ "เปิดรับ 13-17promax" → "เปิดรับ 13-18 Duo"**
เป็นถ้อยคำที่ลูกค้าเห็น จึงถามเจ้าของร้านก่อน — ได้คำยืนยันให้เปลี่ยนเป็น "รับถึง 18 Duo"
ส่วนที่เหลือของประโยคคงเดิมทุกคำ และเพิ่มเทสต์ล็อกช่วงรุ่นในข้อความไว้ ป้องกันลืมอัปเดตรอบหน้า

### การตรวจสอบ
- TDD: เพิ่มเทสต์ก่อน → ล้ม 5 เคสตามคาด → แก้โค้ด → `./gradlew test` 68 เทสต์ผ่านทั้งหมด
- diff `processMessage` ถึงก่อน `getPriceForModel` เทียบ HEAD: ต่างแค่บรรทัดคอมเมนต์หัวตาราง
- ยิง response จริง: 18 / 18 Pro / 18 Pro Max / 18 Duo เสนอราคาครบ 8 งวดตรงตาราง

---

## 2026-08-28 — ซ่อม duplicate UserState + ป้องกัน state race โดยคง Admin handover เดิม

### Requirement
แก้อาการลูกค้าบางรายได้รับ “ระบบประมวลผลขัดข้องชั่วคราว” ซ้ำทุกข้อความ โดยต้องไม่เปลี่ยน Business rule:
- `take_case` ปิดบอทและให้แอดมินคุยเอง
- `resume_bot` กลับ step ที่จำไว้
- ลูกค้าเก่ายังเริ่ม flow ใหม่ผ่านปุ่มเดิมได้

### Root cause ที่แก้
`user_states.line_user_id` ไม่มี uniqueness guarantee ขณะที่ message worker ทำงานพร้อมกันได้ จึงสร้าง state ซ้ำได้
เมื่อ repository ที่ return `Optional<UserState>` พบหลายแถวจะ throw `IncorrectResultSizeDataAccessException` ทั้ง text flow และ admin postback

### ไฟล์หลักที่แก้
| ไฟล์ | การเปลี่ยนแปลง |
|---|---|
| `UserStateIntegrityInitializer.java` | ก่อน app ready: lock ตารางบน PostgreSQL, รวม duplicate, พัก affected user ใน `ADMIN_MODE`, จำ step ที่ไกลที่สุด, สร้าง unique index |
| `UserStateService.java` | race-safe load-or-create; ถ้าอีก instance insert ชนะให้โหลด row ที่ชนะกลับมา |
| `UserConversationLockService.java` | reentrant per-user lock ป้องกัน worker ใน instance เดียวแก้บทสนทนาพร้อมกัน และล้าง lock entry เมื่อหมดงาน |
| `ChatFlowManager.java` | dispatch ทุกข้อความผ่าน per-user lock และ resolver กลาง |
| `LineWebhookController.java` | panic/postback ใช้ resolver และ lock เดียวกัน; แยก postback action เป็นเมธอดเล็กโดยคงข้อความ/transition เดิม |
| `CustomerFollowUpReminderScheduler.java` | recheck state ภายใน user lock ก่อนส่ง reminder ป้องกัน stale scheduler save ย้อน flow |
| tests | เพิ่ม duplicate repair/unique/race/locking/take-case/resume/reminder regression tests |

### Design decisions
1. **Repair ก่อน enforce:** ใช้ `SmartInitializingSingleton` หลัง JPA สร้าง schema แต่ก่อน application ready เพื่อรองรับฐานเดิมที่มี duplicate อยู่แล้ว
2. **Fail safe สำหรับข้อมูลเสีย:** รวมค่าที่ไม่ว่างไว้ใน survivor, บังคับ service ของ resumable STEP เป็น `ผ่อนบอลลูน`, ตั้ง `ADMIN_MODE` และเก็บ step ที่เดินไกลที่สุดใน `previousState` เพื่อไม่ให้บอทเดาขั้นตอนแล้วคุยทับแอดมิน
3. **Database เป็น source of truth:** unique index ป้องกัน duplicate ข้าม process/instance; resolver จัดการ concurrent insert loser โดยไม่ตอบ generic error
4. **ไม่ถือ DB connection ระหว่าง AI/LINE I/O:** serialize ด้วย bounded in-memory keyed lock สำหรับ deployment ปัจจุบันที่มี app instance เดียว; entry ถูก remove เมื่อไม่มีผู้ใช้ lock จึงไม่โตตามจำนวนลูกค้าตลอดกาล
5. **Postback reentrant:** controller และ flow ใช้ lock เดียวกันแบบ reentrant จึงอนุมัติแล้วเรียก flow ต่อใน thread เดิมได้โดยไม่ deadlock

### Alternatives ที่ปฏิเสธ
- เปลี่ยน repository เป็น `List` แล้วหยิบแถวแรก: ซ่อน corruption และปล่อยให้ข้อมูลผิดโตต่อ
- ใส่ unique annotation อย่างเดียว: deployment แรกอาจสร้าง constraint ไม่ได้เพราะ production มี duplicate เดิม
- ลบ duplicate แล้วเดิน flow ต่ออัตโนมัติ: เสี่ยงเลือก state ผิดและบอทคุยทับมนุษย์
- ครอบ flow ทั้งก้อนด้วย DB transaction/advisory transaction lock: ถือ connection ระหว่าง OpenAI/LINE call ขัด performance rule ของโปรเจกต์

### Verification
- `./gradlew clean build --no-daemon` — **68 tests passed, 0 failed, 0 errors**
- H2: repair duplicate, merge fields, preserve resume step, idempotent startup และ reject duplicate ใหม่
- PostgreSQL 14 integration: table lock + repair + unique index ผ่านจริง
- Full Spring Boot context บน PostgreSQL 14: JPA transaction manager + startup initializer ผ่าน
- Concurrency: user เดียวกันไม่รันพร้อมกัน, คนละ user ยังขนานได้, nested controller→flow ไม่ deadlock
- Business regression: take case → `ADMIN_MODE`; resume → previous step; ไม่มี previous → `STEP_1_INFO`; admin mode ยังเงียบ
- Temporary PostgreSQL test databases ถูกลบหลังทดสอบแล้ว

### Performance / Security self-review
- Startup scan ทำครั้งเดียวและใช้ index เดิมช่วยหา duplicate ก่อนแทนด้วย unique index; table lock อยู่เฉพาะช่วง migration สั้นๆ ก่อน ready
- Runtime เพิ่ม map lookup + uncontended lock ต่อข้อความ ไม่มี DB transaction ยาว
- Lock map มี reference-count cleanup ไม่เกิด unbounded user-key leak
- Log รายงานเฉพาะจำนวน row ที่ซ่อม ไม่พิมพ์ LINE user ID หรือข้อมูลลูกค้า
- ไม่มี secret/config ใหม่ และไม่เปลี่ยนข้อความ/เกณฑ์ Business ของ flow

## 2026-08-19 — วิเคราะห์ LINE ยังตอบราคาเก่า + เพิ่ม deployment traceability

### Root cause และหลักฐาน
- Source ปัจจุบันที่ `main`/`origin/main` ระบุ 13 Pro Max = รับซื้อ 7,000 บาท และราคานี้ถูกเพิ่มใน commit `ff84f2a` วันที่ 2026-08-11
- ข้อความในภาพ LINE ระบุ 9,000 บาท ซึ่งตรงแบบ exact fingerprint กับ source ก่อน commit `ff84f2a` (รวมถึงงวด 6 เดือน 2,890 และ 15 เดือน 1,190)
- ราคาไม่ได้เก็บใน DB, `UserState`, AI prompt หรือ Flex template; ทุกครั้งที่เข้า `STEP_5_PRICING` จะเรียก `getPriceForModel()` แล้วสร้าง response ใหม่ทันที
- GitHub Actions ของ commit `ff84f2a` build/push image สำเร็จ แต่ workflow มีเพียง build/push Docker Hub ไม่มีขั้น deploy/pull/restart production ขณะที่ `docker-compose.yaml` ใช้ `build: .` และไม่ได้อ้าง image จาก registry
- สรุป: จุดผิดอยู่หลัง build registry และก่อน runtime production (production ยังรัน container/JAR เก่า) ไม่ใช่ price mapping หรือ response formatter ใน source ปัจจุบัน

### ไฟล์ที่แก้
| ไฟล์ | การเปลี่ยนแปลง |
|---|---|
| `BalloonPriceTableTests.java` | ตรวจ response เต็มแบบ exact ครบ 22 รุ่น, ล็อกไม่ให้ 13 Pro Max ตอบ fingerprint ราคาเก่า, ตรวจ admin card ครบ 130 model-tenor combinations |
| `HealthCheckController.java` | เพิ่ม `buildCommit` ใน `/health` เพื่อพิสูจน์ commit ที่ runtime กำลังรัน |
| `HealthCheckControllerTests.java` | Unit test build identity ใน health response |
| `.github/workflows/main.yml` | บังคับ test ผ่านก่อน build, tag image ทั้ง `latest` และ commit SHA, ใส่ OCI revision label |
| `Dockerfile` | ฝัง `APP_BUILD_COMMIT` และ OCI revision ใน runtime image |
| `BalloonFlowService.java`, `BalloonFlowServiceTests.java` | แก้ comment ตัวอย่างราคาเดิมให้ไม่ขัดกับ rate sheet ปัจจุบัน |

### Design decision
ใช้ build provenance แบบ commit SHA ซึ่งเป็น immutable identifier เพื่อแยกปัญหา source/build/deploy/runtime ได้ตรงจุด โดยยังคงตารางราคาและ flow เดิมทั้งหมด

**Alternative ที่ไม่ทำ:** เพิ่มราคาใน DB หรือ cache invalidation เพราะหลักฐานยืนยันว่าไม่มี persistence/cache ของราคา และจะเพิ่ม complexity โดยไม่แก้ root cause

### Verification
- `./gradlew clean test --no-daemon` — 54 tests, 0 failures, 0 errors
- ตารางราคา: 22 รุ่น, 152 ช่องราคา (22 ราคารับซื้อ + 130 ค่างวด)
- จำลอง response 13 Pro Max ได้ยอดรับซื้อ 7,000 และงวด 6/8/10/12/15 = 2,290/1,790/1,590/1,390/1,090 บาท
- Docker build ในเครื่องนี้ตรวจต่อไม่ได้เพราะ Docker daemon ไม่ได้เปิด; Java build/test และ Dockerfile syntax diff ผ่าน `git diff --check`

### Self-review
- Correctness: ครบ customer response, admin selection, model aliases, unavailable tenor และ stale-rate regression
- Design: ไม่เพิ่ม abstraction ใน pricing path; build identity แยก concern อยู่ที่ health/build pipeline
- Security: เปิดเผยเฉพาะ commit SHA ซึ่งไม่ใช่ secret
- Performance: เพิ่มเพียง string field เดียวใน health response; pricing runtime ไม่เปลี่ยน
- Regression scope: balloon pricing, admin success card, health endpoint, CI image build

## 2026-08-11 — ปรับตารางราคาผ่อนบอลลูนตาม CSV ใหม่ + เลิกรับ iPhone 12

### Requirement
1. ปรับเรทราคาใน `getPriceForModel` ให้ตรงกับ `iphone_balloon_installments.csv` ที่ร้านส่งมา "อย่างแม่นยำทั้งหมด"
2. เปลี่ยนเกณฑ์รับเครื่องเป็น "รับตั้งแต่ iPhone 13 mini ขึ้นไป" (เดิมรับ 12 ขึ้นไป)

### ไฟล์ที่แก้
| ไฟล์ | การเปลี่ยนแปลง |
|---|---|
| `service/flow/BalloonFlowService.java` | ตารางราคา 22 รุ่น (13 mini → 17 Pro Max), รองรับ 17e ในตัวเดารุ่น |
| `util/IphoneModelPolicy.java` | เกณฑ์ 12→13, เพิ่ม 12 เข้ากลุ่มรุ่นที่ไม่รับ, เปลี่ยนชื่อ constant/method ให้สื่อเกณฑ์ใหม่ |
| `service/line/ChatFlowManager.java` | ตามชื่อ method ที่เปลี่ยน |
| `resources/prompt/base-system-prompt.st` | เงื่อนไขรุ่นเครื่อง 12→13 |
| `resources/prompt/extractor-prompt.st` | ช่วงตัวเลขรุ่น 12-17 → 13-17, เพิ่มตัวอย่าง 17e / 17 Air |
| `test/.../BalloonPriceTableTests.java` | ตารางอ้างอิงใหม่ + เคส 21/24 งวด |
| `test/.../IphoneModelPolicyTests.java` | 12 ต้องถูกปฏิเสธ, 13 ขึ้นไปต้องผ่าน |

### สรุปความเปลี่ยนแปลงของข้อมูลราคา
- **20 จาก 22 รุ่นเปลี่ยนราคา** (เหลือ 15 Pro / 15 Pro Max ที่เท่าเดิม) — ราคารับซื้อลดลงเกือบทุกรุ่น เช่น 17 Pro Max 25,000 → 21,000
- **ถอดออก 3 รุ่น:** 12 / 12 Pro / 12 Pro Max
- **เพิ่ม 1 รุ่น:** 17e (รับซื้อ 7,000)
- **งวด 21/24 เหลือแค่ 3 รุ่น:** 16 Pro Max, 17 Pro, 17 Pro Max (เดิม 16 Pro / 17 / 17 Air ก็มี)

### Decision + เหตุผล

**1. Generate โค้ดจาก CSV แทนการพิมพ์มือ**
ตัวเลข 22 รุ่น × สูงสุด 9 ช่อง = ~150 ค่า ถ้าพิมพ์มือมีโอกาสพลาดสูงและตรวจด้วยตายาก
จึงใช้สคริปต์อ่าน CSV แล้ว generate ทั้ง `case` ในโค้ดและตารางอ้างอิงในเทสต์จากแหล่งเดียวกัน
พร้อม validate อัตโนมัติ 2 ข้อ: (ก) งวดต้องต่อเนื่องไม่เว้นช่วง (ข) งวดยาวกว่าต้องจ่ายต่อเดือนถูกกว่า — ผ่านทั้ง 22 แถว

**2. คงโครงสร้าง `BalloonPrice(buyPrice, Map<Integer,Integer>)` เดิม**
CSV ใหม่ยังเป็น "prefix ต่อเนื่อง" ทุกแถว (ไม่มีรุ่นไหนข้ามงวด เช่นมี 18 แต่ไม่มี 15)
โครงสร้างเดิมกับ `price(buy, int...)` จึงรองรับได้โดยไม่ต้องแก้ — ไม่มีเหตุให้เปลี่ยน design
> **Alternative ที่ปฏิเสธ:** ทำ `Map<Integer,Integer>` แบบ sparse ให้กรอกงวดเป็นคู่ key-value
> — ปฏิเสธเพราะอ่านยากกว่า ไม่ตรงกับรูปตารางที่ร้านใช้ และไม่มี requirement รองรับ (YAGNI)

**3. เลิกรับ 12 ที่ `IphoneModelPolicy` ไม่ใช่ที่ตารางราคา**
ถ้าปล่อยให้ 12 ผ่านคัดกรองแล้วไปตกที่ "ไม่มีราคา" ตอน STEP_5 ลูกค้าจะเสียเวลาตอบคำถาม
คัดกรอง 8 ข้อจนจบก่อนถึงจะรู้ว่าร้านไม่รับ — คัดออกตั้งแต่ STEP_2 ตรงกับหลัก Fail Fast (coder.md 9.5)

**4. เปลี่ยนชื่อ `UNSUPPORTED_BELOW_IPHONE_12_MESSAGE` → `..._13_MESSAGE`**
ชื่อต้องบอกเจตนาให้ตรงความจริง (coder.md 9.2 / 12.4.11) การทิ้งเลข 12 ไว้ทั้งที่เกณฑ์เป็น 13
คือ comment ที่โกหกในรูปของชื่อตัวแปร กระทบ 3 ไฟล์ แต่คุ้มกับความชัดเจนระยะยาว

**5. รวมกฎรุ่นที่ไม่รับเป็น constant เดียว (`UNSUPPORTED_MODEL_ALTERNATIVES`)**
เดิม regex 2 ตัวเขียนรายการรุ่นซ้ำกันคำต่อคำ — เพิ่ม 12 เข้าไปต้องแก้ 2 ที่และพลาดง่าย
ตอนนี้แก้ที่เดียว (DRY) ส่วน `(?!\d)` ยังทำหน้าที่กัน 13-17 ไม่ให้ติดร่างแหของกฎ `[1-9]`

**6. ตัวเดารุ่น: `16e` → รองรับ `1[67]e`**
17e เป็นรุ่นใหม่ในตาราง ถ้าไม่แก้ ตอน OpenAI ล่มแล้วลูกค้าพิมพ์ "17e" จะถูกตีเป็น "17"
แล้วเสนอราคา 13,000 แทนที่จะเป็น 7,000 (ต่างเกือบเท่าตัว)

**7. Optimization ที่พิจารณาแล้วไม่ทำ**
`getPriceForModel` สร้าง `LinkedHashMap` ใหม่ทุกครั้งที่เรียก — พิจารณาทำเป็น static map ที่สร้างครั้งเดียว
แต่เมธอดนี้ถูกเรียกแค่ ~2 ครั้งต่อ 1 การสนทนา (ตอนเสนอราคา + ตอนลูกค้าเลือกงวด) ไม่ใช่ hot path
การ cache จะแลกความอ่านง่ายของตารางที่เรียงตรงกับ CSV ไปโดยไม่ได้ประโยชน์วัดได้ (coder.md 9.10 no premature optimization)

### การตรวจสอบ
- `./gradlew build` — 50 เทสต์ ผ่านทั้งหมด
- `BalloonPriceTableTests` ล็อกทุกรุ่น ทุกงวด เทียบ CSV ตัวต่อตัว + ยืนยันว่างวดที่ตารางเว้นว่างต้องไม่ถูกเสนอ
- ยิง response จริงตรวจด้วยตา: 13 mini / 13 Pro Max / 17e / 17 / 17 Pro Max เสนอราคาถูกทุกช่อง
  และ 12 / 12 Pro Max / 11 Pro Max ถูกปฏิเสธด้วยข้อความ "รับ 13-17promax"

### Self-review (checklist ข้อ 10 + 12.5)
- Correctness: edge case งวดที่รุ่นไม่มี, ชื่อรุ่นหลายรูปแบบ, รุ่นนอกตาราง → มีเทสต์ครอบทั้งหมด
- Design: ไม่มี pattern ใหม่ ไม่มี abstraction เพิ่ม
- Security: ไม่มี input ใหม่จากภายนอก / ไม่มี secret
- Performance: ไม่มี query, ไม่มี I/O, ไม่มี loop ที่โตตาม input
- Maintainability: ตัวเลขทั้งหมดมาจาก CSV แหล่งเดียว มี comment บอกที่มาไว้ทั้งในโค้ดและเทสต์
