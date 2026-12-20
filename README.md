# Family Screen Safety (Complete Package)

## 1. Deploy เว็บจริงให้แชร์ข้ามเครื่องได้ (Render)
1. แตกไฟล์ ZIP นี้แล้วอัปโหลดทั้งโฟลเดอร์ขึ้น **GitHub** (repo ใหม่)
2. เข้า [https://render.com](https://render.com) → **New +** → **Blueprint** (หรือ **Web Service**)
3. เลือก repo GitHub ของคุณ → Render จะอ่านไฟล์ `render.yaml` อัตโนมัติ (ตั้ง `rootDir: backend`, `npm install`, `npm start`, และสร้าง `JWT_SECRET` ให้เอง)
4. กด **Apply / Deploy** แล้วรอประมาณ 1–2 นาที จะได้ลิงก์ เช่น `https://family-screen-safety.onrender.com`
5. วิธีใช้งานข้าม 2 เครื่อง:
   - เครื่องที่ต้องการแชร์: เปิด `https://<URL-ของคุณ>/share`
   - เครื่องที่ต้องการดู: เปิด `https://<URL-ของคุณ>/watch` แล้วกรอกรหัสจับคู่

## 2. Build แอป Android APK
1. เปิดไฟล์ `android/app/src/main/java/com/family/screensafety/MainActivity.kt`
2. เปลี่ยนค่า `SERVER_URL` จาก `"https://your-domain.com"` เป็น URL จริงที่ได้จาก Render
3. รันคำสั่ง:
```bash
cd android
./gradlew assembleDebug
# APK: app/build/outputs/apk/debug/app-debug.apk
```
หมายเหตุ: ไฟล์ `ScreenShareService.kt` เชื่อมต่อ WebRTC + MediaProjection + Camera2 + Socket.IO ไว้ให้ครบแล้ว แต่ควรทดสอบ compile ด้วย `./gradlew assembleDebug` ใน Android Studio อีกครั้งเพื่อปรับ signature หากเวอร์ชันไลบรารีมีการเปลี่ยนแปลง
