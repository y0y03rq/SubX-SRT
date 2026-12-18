# SubX Studio Pro

แอปพลิเคชันสร้าง แปล และแก้ไขซับไตเติลบน Android แบบครบวงจร รองรับการถอดเสียงออฟไลน์ด้วย **SenseVoice INT8 (Sherpa-ONNX)** พร้อม **Smart VAD**, แปลภาษาไทยอัตโนมัติด้วย **Groq / Gemini**, และตัวเล่นวิดีโอพรีวิวซับสด

## ฟีเจอร์หลัก
- **Offline ASR (SenseVoice INT8 + Smart VAD):** ถอดเสียงออฟไลน์ 16kHz Mono พร้อมตัดช่วงเงียบอัตโนมัติและดาวน์โหลดโมเดลได้ในแท็บ Settings
- **AI Translation + Thai Naturalizer:** แปลซับเป็นภาษาไทยพร้อมเกลาสำนวนให้เป็นธรรมชาติ
- **Multi-File Batch Queue:** เลือกหลายวิดีโอเข้าคิวจากหน้า Home ถอดเสียงและแปลไทยต่อเนื่องเบื้องหลัง พร้อมบันทึก `.srt` ลงโฟลเดอร์ `Downloads/SubX_SRT/` โดยตรง
- **Foreground Service & Checkpointing:** รันงานเบื้องหลังได้แม้อยู่หน้าจอล็อก พร้อมระบบบันทึกจุดค้างและปุ่มยกเลิก
- **Studio Pro Editor:** พรีวิววิดีโอพร้อมซับสด (สลับซับไทย/ซับคู่), นำเข้า `.SRT`/`.VTT`, ขยับเวลา `-0.5s`/`+0.5s`, ค้นหา-แทนที่คำทั้งไฟล์, ตัดบรรทัดอัตโนมัติ, Undo/Redo และส่งออก `SRT / VTT / TXT / ZIP`
- **GitHub Actions CI/CD:** บิลด์ APK อัตโนมัติทุกครั้งที่ push และออก GitHub Release อัตโนมัติเมื่อ push tag `v*`

## การบิลด์บน Termux (Android)
```bash
gradle assembleDebug -Pandroid.aapt2FromMavenOverride=$PREFIX/bin/aapt2
```

## การออกเวอร์ชันบน GitHub Release
```bash
git tag v1.0.0
git push origin v1.0.0
```
