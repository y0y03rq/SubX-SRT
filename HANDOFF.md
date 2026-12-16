# HANDOFF.md — SubX Video Player 4.6.1 Reverse Engineering Handoff

**Project:** SubX Video Player  
**APK:** SubXVideoPlayer_4.6.1.apk  
**Original APK Path:** `/storage/emulated/0/MT2/apks/SubX Video Player_4.6.1.apk`  
**Working Copy:** `/data/local/tmp/eta/work/subx_handoff/SubXVideoPlayer_4.6.1.apk`  
**Decoded Output:** `/data/local/tmp/eta/work/subx_decoded/`  
**Handoff Doc:** `/data/local/tmp/eta/work/subx_handoff/HANDOFF.md`  
**Version:** 4.6.1 (versionCode 83)  
**Package:** `com.anroyal.subxplayer`  
**Framework:** Flutter + Dart  
**Arch:** arm64-v8a  
**Modder:** Hemant Singh / "Mod By El_a Official" (see `assets/El_a credit.xml`, `res/xml/Credit.txt`)

---

## 📋 สารบัญ (Table of Contents)

1. [โครงสร้างแอปและหน้าจอทั้งหมด](#1-โครงสร้างแอปและหน้าจอทั้งหมด)
2. [ระบบ Transcribe (พูดเป็นข้อความ)](#2-ระบบ-transcribe)
3. [ระบบ Subtitle & Styling](#3-ระบบ-subtitle--styling)
4. [ระบบ Settings & Preferences](#4-ระบบ-settings--preferences)
5. [ไฟล์อ้างอิงทั้งหมดใน `subx_decoded/`](#5-ไฟล์อ้างอิงทั้งหมด)

---

## 1) โครงสร้างแอปและหน้าจอทั้งหมด
(App Structure & All Screens)

### 1.1 Manifest & App Identity
- **ไฟล์อ้างอิง:** `/data/local/tmp/eta/work/subx_decoded/AndroidManifest.xml` (binary XML, อ่านผ่าน `strings`)
- **Package name:** `com.anroyal.subxplayer`
- **App name:** `SubX Video Player`
- **Version:** `4.6.1` / versionCode `83`
- **minSdkVersion / targetSdkVersion:** อ่านจาก manifest binary (ไม่สามารถถอดข้อความได้โดยตรงในสภาพแวดล้อมนี้)
- **Application class:** `com.anroyal.subxplayer.SubxApplication`
- **Launcher Activity:** `com.anroyal.subxplayer.MainActivity`

### 1.2 Components (จาก strings ใน `AndroidManifest.xml` + `libapp.so`)

| Component | Class / Path | ไฟล์อ้างอิง |
|-----------|-------------|-------------|
| Activity | `com.anroyal.subxplayer.MainActivity` | `AndroidManifest.xml` |
| Activity | `com.anroyal.subxplayer.CastAActionReceiver` | `AndroidManifest.xml` |
| Service | `com.anroyal.subxplayer.CastForegroundService` | `AndroidManifest.xml` |
| Service | `com.anroyal.subxplayer.TaskRemovalBridgeService` | `AndroidManifest.xml` |
| Service (Dart) | `EmbeddedSubtitleCacheService` | `lib/arm64-v8a/libapp.so` |
| Service (Dart) | `EmbeddedSecondarySubtitleHarvestService` | `lib/arm64-v8a/libapp.so` |
| Service (Dart) | `EmbeddedSubtitleHarvestService` | `lib/arm64-v8a/libapp.so` |
| Receiver | `CastAActionReceiver` | `AndroidManifest.xml` |
| Provider | `com.google.android.datatransport.cct.CctBackendFactory` | `AndroidManifest.xml` |
| Provider | `com.anroyal.subxplayer.startup.InitializationProvider` | `AndroidManifest.xml` |
| Provider | Firebase/MLKit/AdMob/Play billing providers | `AndroidManifest.xml` |

### 1.3 Flutter Screens (Dart UI Screens)
พบจาก strings ใน `lib/arm64-v8a/libapp.so`:

| Screen | Dart Path | คำอธิบาย |
|--------|-----------|-----------|
| Home Screen | `package:subx_player/ui/screens/home_screen.dart` | หน้าแรก รายการวิดีโอ ไลบรารี |
| Player Screen | `package:subx_player/ui/screens/player_screen.dart` | หน้าปรับเล่นวิดีโอหลัก |
| Player Advanced Settings | `package:subx_player/ui/screens/player_advanced_settings_screen.dart` | การตั้งค่าขั้นสูงสำหรับผู้เล่น |
| Player Controls Settings | `package:subx_player/ui/screens/player_controls_settings_screen.dart` | การตั้งค่าการควบคุมผู้เล่น |
| Settings Screen | `package:subx_player/ui/screens/settings_screen.dart` | หน้าการตั้งค่าหลัก |

### 1.4 Bottom Sheets / Dialogs (Dart)
| Sheet/Dialog | Dart Path | คำอธิบาย |
|-------------|-----------|-----------|
| Cached Subtitles Dialog | `package:subx_player/ui/widgets/sheets/cached_subtitles_dialog.dart` | กล่องโต้ตอบซับไตเติลที่แคชไว้ |
| Subtitle Color Palette | `package:subx_player/ui/widgets/sheets/subtitle_color_palette.dart` | เลือกสีซับไตเติล |
| Subtitle Export Format Picker | `package:subx_player/ui/widgets/sheets/subtitle_export_format_picker_dialog.dart` | เลือกรูปแบบส่งออกซับไตเติล |
| Subtitle Settings Sheet | `package:subx_player/ui/widgets/sheets/subtitle_settings_sheet.dart` | แผงตั้งค่าซับไตเติล |
| Translation Settings Sheet | `package:subx_player/ui/widgets/sheets/translation_settings_sheet.dart` | แผงตั้งค่าการแปล |
| TTS Settings Bottom Sheet | `package:subx_player/ui/widgets/sheets/tts_settings_bottom_sheet.dart` | แผงตั้งค่า TTS (ข้อความเป็นเสียง) |

### 1.5 Providers & State Management (Dart)
| Provider | Dart Path | หน้าที่ |
|----------|-----------|--------|
| Cached Subtitles Provider | `package:subx_player/providers/cached_subtitles_provider.dart` | จัดการซับไตเติลที่แคช |
| Embedded Subtitle Cache Provider | `package:subx_player/providers/embedded_subtitle_cache_provider.dart` | แคชซับไตเติลที่ฝังในวิดีโอ |
| Embedded Subtitle Harvest Provider | `package:subx_player/providers/embedded_subtitle_harvest_provider.dart` | ดึงซับไตเติลที่ฝังจากวิดีโอ |
| Equalizer Settings Provider | `package:subx_player/providers/equalizer_settings_provider.dart` | ตั้งค่า equalizer |
| Gesture Settings Provider | `package:subx_player/providers/gesture_settings_provider.dart` | ตั้งค่าท่าทางสัมผัส |
| Player Settings Provider | `package:subx_player/providers/player_settings_provider.dart` | ตั้งค่าผู้เล่นหลัก |
| Premium Settings Provider | `package:subx_player/providers/premium_settings_provider.dart` | ตั้งค่าระดับพรีเมียม (SubX+) |
| Subtitle Generation Settings Provider | `package:subx_player/providers/subtitle_generation_settings_provider.dart` | ตั้งค่าการสร้างซับไตเติล |
| Subtitle Settings Provider | `package:subx_player/providers/subtitle_settings_provider.dart` | ตั้งค่าซับไตเติลทั่วไป |
| Translation Settings Provider | `package:subx_player/providers/translation_settings_provider.dart` | ตั้งค่าการแปลซับไตเติล |

### 1.6 Services & Utils (Dart)
| Class | Dart Path | หน้าที่ |
|-------|-----------|--------|
| EmbeddedSubtitleCacheService | `package:subx_player/services/embedded_subtitle_cache_service.dart` | บริการแคชซับไตเติลที่ฝัง |
| EmbeddedSubtitleHarvestService | `package:subx_player/utils/embedded_subtitle_harvest_service.dart` | ดึงซับไตเติลที่ฝังจากไฟล์วิดีโอ |
| EmbeddedSecondarySubtitleHarvestService | `package:subx_player/utils/embedded_secondary_subtitle_harvest_service.dart` | ดึงซับไตเติลรองที่ฝัง |
| AdaptiveSubtitlePositioning | `package:subx_player/utils/adaptive_subtitle_positioning.dart` | ปรับตำแหน่งซับไตเติลแบบปรับตามบริบท |
| Settings Preloader | `package:subx_player/utils/settings_preloader.dart` | โหลดการตั้งค่าล่วงหน้า |
| Subtitle Settings Action | `package:subx_player/utils/subtitle_settings_action.dart` | ดำเนินการตั้งค่าซับไตเติล |
| Player Screen Lifecycle Policy | `package:subx_player/utils/player_screen_lifecycle_policy.dart` | นโยบายวงจรชีวิตหน้าผู้เล่น |

### 1.7 Models (Dart)
| Model | Dart Path |
|-------|-----------|
| CachedSubtitleInfo | `package:subx_player/models/cached_subtitle_info.dart` |
| CachedSubtitleUrl | `package:subx_player/models/cached_subtitle_url.dart` |
| RepeatSettingsTarget | `package:subx_player/models/repeat_settings_target.dart` |
| SubtitleTrack | `package:subx_player/providers/...` (참조) |
| SubtitleLanguagePref | `package:subx_player/providers/...` (참조) |
| OfflineWhisperModelConfig | `package:subx_player/...` (참조) |
| SherpaOnnxOfflineWhisperModelConfig | `package:subx_player/...` (참조) |
| TenVadModelConfig | `package:subx_player/...` (참조) |
| OfflineCohereTranscribeModelConfig | `package:subx_player/...` (참조) |
| BilingualTtsVoice | `package:subx_player/...` (참조) |
| BilingualTtsController | `package:subx_player/...` (참조) |
| BilingualTtsSettings | `package:subx_player/...` (참조) |
| DualSubtitleLayoutMode | `package:subx_player/...` (참조) |
| SecondarySubtitlePosition | `package:subx_player/...` (참조) |
| SubtitleExportFormat | `package:subx_player/...` (참조) |
| CachedSubtitleType | `package:subx_player/...` (참조) |
| EmbeddedSubtitleCacheStatus | `package:subx_player/...` (참조) |

### 1.8 Screen Flow (การเชื่อมหน้าจอ)
```
Home Screen
  ├── Player Screen (เลือกวิดีโอ)
  │     ├── Subtitle Settings Sheet (ตั้งค่าซับไตเติล)
  │     ├── Translation Settings Sheet (ตั้งค่าแปล)
  │     ├── TTS Settings Bottom Sheet (ตั้งค่า TTS)
  │     ├── Cached Subtitles Dialog (จัดการซับไตเติลแคช)
  │     └── Player Controls Settings (ตั้งค่าปุ่มควบคุม)
  │           └── Player Advanced Settings (ตั้งค่าขั้นสูง)
  Settings Screen (ตั้งค่าระบบ)
        ├── Subtitle Settings
        ├── Translation Settings
        ├── TTS Settings
        └── Equalizer / Gesture / Player Controls
```

---

## 2) ระบบ Transcribe (พูดเป็นข้อความ)
### 2.1 ภาพรวม
ระบบ Transcribe ใช้สำหรับสร้างซับไตเติลจากเสียงในวิดีโอโดยใช้โมเดล Whisper แบบออฟไลน์ ร่วมกับ VAD (Voice Activity Detection) เพื่อตัดเฉพาะส่วนที่มีเสียงพูด

### 2.2 Engine / Model / VAD
| องค์ประกอบ | รายละเอียด | ไฟล์อ้างอิง |
|------------|-----------|-------------|
| **ASR Engine** | Whisper (Offline, ผ่าน Sherpa-ONNX) | `lib/arm64-v8a/libapp.so`, `lib/arm64-v8a/libsherpa-onnx-c-api.so`, `lib/arm64-v8a/libsherpa-onnx-cxx-api.so` |
| **VAD Model** | Silero VAD (`silero_vad.onnx`) | `assets/flutter_assets/assets/models/silero_vad.onnx` |
| **VAD Config** | `SileroVadModelConfig`, `VoiceActivityDetector` | `lib/arm64-v8a/libapp.so` |
| **Alternative VAD** | TenVad (`TenVadModelConfig`) | `lib/arm64-v8a/libapp.so` |
| **Transcribe Alt** | Cohere Transcribe (`OfflineCohereTranscribeModelConfig`) | `lib/arm64-v8a/libapp.so` |
| **ONNX Runtime** | `libonnxruntime.so` | `lib/arm64-v8a/libonnxruntime.so` |
| **Translation** | ML Kit Translator (`com.google.mlkit...`) | `AndroidManifest.xml`, `lib/arm64-v8a/libapp.so` |

### 2.3 Whisper Models (ดาวน์โหลดจาก `catalog.subx.app`)
| Model | Encoder | Decoder | Tokens | ไฟล์อ้างอิง |
|-------|---------|---------|--------|-------------|
| Whisper Base | `base-encoder.int8.onnx` | `base-decoder.int8.onnx` | `base-tokens.txt` | `lib/arm64-v8a/libapp.so` (strings) |
| Whisper Base English | `base.en-encoder.int8.onnx` | `base.en-decoder.int8.onnx` | `base.en-tokens.txt` | `lib/arm64-v8a/libapp.so` (strings) |
| Whisper Small | `small-encoder.int8.onnx` | `small-decoder.int8.onnx` | `small-tokens.txt` | `lib/arm64-v8a/libapp.so` (strings) |
| Base URL | `https://catalog.subx.app/asr_models/v1/` | — | — | `lib/arm64-v8a/libapp.so` (strings) |

### 2.4 พารามิเตอร์ทั้งหมด (Transcribe Parameters)
| พารามิเตอร์ | คำอธิบาย | ที่มา |
|------------|-----------|------|
| `vad_t` | VAD threshold / เวลาตรวจจับเสียง | `SubtitlePipelineTuning(vad_t=...)` ใน `libapp.so` |
| `audioEngineMode` | โหมดเครื่องเสียง (ส่งผลต่อการถอดเสียง) | `AudioEngineMode` ใน `libapp.so` |
| `tenVad` | ใช้ TenVad แทนหรือเสริม Silero VAD | `lib/arm64-v8a/libapp.so` |
| `cohereTranscribe` | ใช้ Cohere Transcribe เป็น engine ทางเลือก | `lib/arm64-v8a/libapp.so` |
| Model size | base / base.en / small (กระทบความเร็วและความแม่นยำ) | `lib/arm64-v8a/libapp.so` |
| Model download size | Whisper ใหญ่สุดประมาณ 375 MB | `lib/arm64-v8a/libapp.so` (strings หลายภาษา) |

### 2.5 การทำงานเบื้องหลัง (Background Work)
1. เลือกไฟล์วิดีโอหรือเสียง → แยกแทร็กเสียงด้วย FFmpeg (`libavcodec.so`, `libavformat.so`, `libavutil.so`, `libswresample.so`)
2. ส่งเสียงผ่าน Silero VAD เพื่อแบ่งส่วนที่มีเสียงพูด (voice activity segments)
3. ส่งแต่ละส่วนเข้าสู่ Whisper Encoder/Decoder (ผ่าน ONNX Runtime)
4. ได้ข้อความถอดเสียงเป็นซับไตเติล (SRT/VTT)
5. แคชผลลัพธ์ไว้ใน `subx_database.sqlite` และไฟล์แคชซับไตเติล
6. รองรับการแปลอัตโนมัติด้วย ML Kit (Auto_Translation)

### 2.6 สถานะการทำงาน (Status)
- `cached subtitles for video` — ซับไตเติลที่แคชสำหรับวิดีโอ
- `cached subtitles from disk` — อ่านซับไตเติลจากดิสก์
- `detected subtitles are cached` — ตรวจพบซับไตเติลแล้วแคชไว้
- `All models already downloaded` — โมเดลดาวน์โหลดครบแล้ว
- `Models missing. Starting background download...` — กำลังดาวน์โหลดโมเดลเบื้องหลัง
- `EmbeddedSubtitleCacheStatus` — สถานะแคชซับไตเติลที่ฝัง
- `EmbeddedSubtitleCacheCancelledException` — ข้อผิดพลาดเมื่อยกเลิกการแคช

---

## 3) ระบบ Subtitle & Styling
### 3.1 รูปแบบไฟล์ที่รองรับ
| รูปแบบ | รายละเอียด | ไฟล์อ้างอิง |
|--------|-----------|-------------|
| **SRT** | รูปหลัก รองรับทั้งฝังและภายนอก | `assets/flutter_assets/assets/videos/demo.en.srt`, `-c:s srt -f srt` ใน `libapp.so` |
| **VTT** | WebVTT รองรับนำเข้าและส่งออก | `lib/arm64-v8a/libapp.so` (strings "from VTT file") |
| **TXT** | ข้อความธรรมดา ส่งออกได้ | `como SRT, VTT, TXT o PDF` ใน `libapp.so` |
| **PDF** | ส่งออกเป็นไฟล์ PDF | `lib/arm64-v8a/libapp.so` (strings) |
| **ASS/SSA** | รูปแบบซับไตเติลขั้นสูง (จาก regex `cached_.+\\.(srt|ass|ssa|vtt)$`) | `lib/arm64-v8a/libapp.so` |
| **Embedded** | ซับไตเติลที่ฝังในคอนเทนเนอร์วิดีโอ (ผ่าน FFmpeg/mpv) | `Embedded subtitle codec is unsupported by FFmpeg build` |
| **YouTube** | ซับไตเติลจาก YouTube catalog | `assets/flutter_assets/assets/yt_catalog/catalog.en.json` |

### 3.2 การปรับแต่งสไตล์ซับไตเติล (Subtitle Styling)
จากสตริง CSS/HTML ใน `lib/arm64-v8a/libapp.so`:

| ออปชัน | ค่าเริ่มต้น / ตัวอย่าง | คำอธิบาย |
|--------|----------------------|-----------|
| **สีตัวอักษร** | `#ffffff`, `#FFFF00` | สีฟอนต์ซับไตเติล |
| **สีพื้นหลัง** | `rgba(0, 0, 0, ...)`, `transparent` | พื้นหลังซับไตเติล |
| **ฟอนต์** | `Arial, Helvetica, sans-serif`, `Roboto, Arial, Helvetica, sans-serif` | Font family |
| **ขนาดฟอนต์** | `42px` | ขนาดตัวอักษรซับไตเติล |
| **น้ำหนักฟอนต์** | `bold`, `normal` | Bold / Normal |
| **เงาข้อความ** | `1px 1px 2px rgba(0, 0, 0, 0.9)` | Text shadow |
| **ขอบ/เส้นขีด** | `decorationColor`, `decorationStyle`, `decorationThickness` | เส้นขีดใต้ข้อความ |
| **ตำแหน่ง** | Adaptive positioning (controls hidden/visible), stacked block position | ปรับตำแหน่งตามสถานะควบคุม |
| **ซิงก์เวลา** | `cue_start_time_ms`, `sync_secondary_delay_with_primary` | หน่วงเวลาซับรองเทียบกับหลัก |
| **Dual Subtitle** | Primary + Secondary, `cast_dual_subtitle_above`, `cast_dual_subtitle_below` | ซับไตเติลคู่ (หลัก+รอง) |

### 3.3 ตำแหน่งซับไตเติล (Adaptive Subtitle Positioning)
จาก `package:subx_player/utils/adaptive_subtitle_positioning.dart`:

| โหมด | ตำแหน่ง |
|------|---------|
| Primary (controls hidden) | ปรับตามสถานะซ่อนการควบคุม |
| Primary (controls visible) | ปรับตามสถานะแสดงการควบคุม |
| Primary (non-adaptive) | ตำแหน่งคงที่ |
| Secondary (controls hidden) | ซับรองเมื่อซ่อนควบคุม |
| Secondary (controls visible) | ซับรองเมื่อแสดงควบคุม |
| Secondary (non-adaptive) | ตำแหน่งซับรองคงที่ |
| Stacked block (controls hidden) | วางซ้อนเป็นก้อนเมื่อซ่อนควบคุม |
| Stacked block (controls visible) | วางซ้อนเป็นก้อนเมื่อแสดงควบคุม |

### 3.4 ซับไตเติลคู่ (Dual Subtitle)
| คลาส/ enum | คำอธิบาย |
|------------|-----------|
| `DualSubtitleLayoutMode` | โหมดレイเอาต์ซับคู่ |
| `SecondarySubtitlePosition` | ตำแหน่งซับรอง (above / below) |
| `cast_dual_subtitle_above` | วางซับรองเหนือซับหลัก (ขณะคาสต์) |
| `cast_dual_subtitle_below` | วางซับรองใต้ซับหลัก (ขณะคาสต์) |
| `sync_secondary_delay_with_primary` | ซิงก์หน่วงเวลาซับรองกับหลัก (0/1 ใน DB) |

### 3.5 ซับไตเติลแคช (Cached Subtitles)
| คลาส | Dart Path | หน้าที่ |
|-------|-----------|--------|
| CachedSubtitleInfo | `package:subx_player/models/cached_subtitle_info.dart` | ข้อมูลซับไตเติลที่แคช |
| CachedSubtitleUrl | `package:subx_player/models/cached_subtitle_url.dart` | URL ของซับไตเติลที่แคช |
| CachedSubtitleSelection | `package:subx_player/providers/...` | การเลือกซับไตเติลจากแคช |
| CachedSubtitleType | `package:subx_player/providers/...` | ประเภทซับไตเติล (embedded/cached/external) |
| CachedSubtitlesDialog | `package:subx_player/ui/widgets/sheets/cached_subtitles_dialog.dart` | dialog จัดการซับไตเติลแคช |
| EmbeddedSubtitleCacheService | `package:subx_player/services/embedded_subtitle_cache_service.dart` | บริการแคชซับไตเติลที่ฝัง |
| EmbeddedSubtitleHarvestService | `package:subx_player/utils/embedded_subtitle_harvest_service.dart` | ดึงซับไตเติลที่ฝังจากไฟล์วิดีโอ |

### 3.6 การส่งออกซับไตเติล (Export)
| รูปแบบส่งออก | รายละเอียด |
|-------------|-----------|
| SRT | ส่งออกเป็นไฟล์ STR มาตรฐาน |
| VTT | ส่งออกเป็น WebVTT |
| TXT | ส่งออกเป็นข้อความธรรมดา |
| PDF | ส่งออกเป็นไฟล์ PDF |
| Anki | สร้างการ์ด Anki จากบรรทัดซับไตเติลพร้อมคลิปเสียง (`ankiExportEnabled`, `AnkiExportResult`) |

คลาสที่เกี่ยวข้อง: `SubtitleExportFormat`, `subtitle_export_format_picker_dialog.dart`

---

## 4) ระบบ Settings & Preferences
### 4.1 ที่เก็บข้อมูล
| ที่เก็บ | ไฟล์/Path | คำอธิบาย |
|--------|-----------|-----------|
| **SharedPreferences / DataStore** | ผ่าน AndroidX Datastore (`androidx.datastore_datastore-preferences`) | คีย์-値 การตั้งค่าแอป |
| **SQLite Database** | `subx_database.sqlite`, `subx_database.sqlite-journal`, `subx_database.sqlite-wal`, `subx_database.sqlite-shm` | ฐานข้อมูลวิดีโอ ซับไตเติล ตำแหน่งที่เล่นถึง |
| **Backup rules** | `res/xml/backup_rules.xml` | กำหนดให้สำรอง sharedpref และ subx_database.sqlite |
| **Data extraction rules** | `res/xml/data_extraction_rules.xml` | กฎสำหรับการดึงข้อมูลออก (sharedpref, database) |
| **FileProvider paths** | `res/xml/file_paths.xml` | cache-path, external-cache-path, external-files-path, files-path, share, share_plus, image_provider |

### 4.2 รายชื่อคีย์ทั้งหมดใน SharedPreferences / DataStore

#### การตั้งค่าทั่วไป (General)
| คีย์ | ชนิด | ค่าเริ่มต้น | คำอธิบาย |
|------|------|-----------|-----------|
| `advanced_subtitle_features` | boolean | false | เปิดฟีเจอร์ซับไตเติลขั้นสูง |
| `audio_engine_mode` | string/enum | — | โหมดเครื่องเสียง (`AudioEngineMode`) |
| `auto_pause` | boolean | — | หยุดอัตโนมัติเมื่อหยุดมอง |
| `auto_pause_duration` | int | — | ระยะเวลาก่อนหยุดอัตโนมัติ (ms) |
| `bookmark_subtitle_export` | boolean | — | ส่งออกรอยบุ๊คมาร์กเป็นซับไตเติล |
| `default_aspect_ratio` | string | — อัตราส่วนหน้าจอเริ่มต้น |
| `default_orientation` | string | — | ทิศทางหน้าจอเริ่มต้น |
| `default_playback_speed` | float | 1.0 | ความเร็วเล่นเริ่มต้น |
| `double_tap_subtitle_seek` | boolean | — | แตะสองครั้งเพื่อข้ามซับไตเติล |
| `equalizer_enable_switch` | boolean | false | เปิดใช้งาน equalizer |
| `equalizer_settings_v1` | object | — | การตั้งค่า equalizer เวอร์ชัน 1 |
| `player_controls_visibility_settings_v1` | object | — | การตั้งค่าการมองเห็นปุ่มควบคุม |
| `is_first_cast` | boolean | false | เป็นการคาสต์ครั้งแรกหรือไม่ |
| `is_on_local_network` | boolean | — | อยู่ในเครือข่ายท้องถิ่นหรือไม่ |
| `last_position_ms` | long | 0 | ตำแหน่งเล่นล่าสุด (มิลลิวินาที) |
| `original_subtitle_hash` | string | — | แฮชซับไตเติลต้นฉบับ |
| `outline_variant` | string/enum | — | รูปแบบเส้นขอบซับไตเติล |

#### การตั้งค่าซับไตเติล (Subtitle)
| คีย์ | ชนิด | ค่าเริ่มต้น | คำอธิบาย |
|------|------|-----------|-----------|
| `settings_primary_subtitle_language_row` | string | — | ภาษาซับไตเติลหลัก |
| `settings_secondary_subtitle_language_row` | string | — | ภาษาซับไตเติลรอง |
| `settings_category_subtitles` | section | — | หมวดการตั้งค่าซับไตเติล |
| `subtitle_settings_key` | object | — | คีย์หลักของการตั้งค่าซับไตเติล |

#### การตั้งค่าแปล (Translation)
| คีย์ | ชนิด | ค่าเริ่มต้น | คำอธิบาย |
|------|------|-----------|-----------|
| `settings_translation_source_language_row` | string | — | ภาษาต้นทางสำหรับแปล |
| `settings_translation_target_language_row` | string | — | ภาษาปลายทางสำหรับแปล |
| `translation_settings_sheet` | sheet | — | แผงตั้งค่าการแปล |
| `youtube_secondary_subtitle_language` | string | — | ภาษาซับรองจาก YouTube |

#### TTS (ข้อความเป็นเสียง)
| คีย์ | ชนิด | ค่าเริ่มต้น | คำอธิบาย |
|------|------|-----------|-----------|
| `share_subtitle_audio` | boolean | — | แชร์เสียงซับไตเติล |
| `shareSubtitleAudioEnabled` | boolean | false | เปิดแชร์เสียงซับไตเติล |
| `tts_settings_bottom_sheet` | sheet | — | แผงตั้งค่า TTS |

#### อื่น ๆ
| คีย์ | ชนิด | ค่าเริ่มต้น | คำอธิบาย |
|------|------|-----------|-----------|
| `ankiExportEnabled` | boolean | false | เปิดส่งออกไปยัง Anki |
| `audioPreferredLanguage` | string | — | ภาษาเสียงที่ต้องการ |
| `tenVad` | boolean | false | ใช้ TenVad เป็น VAD |
| `analytics_app_first_open_logged` | boolean | false | บันทึกการเปิดแอปครั้งแรก |
| `analytics_first_cast_logged` | boolean | false | บันทึกการคาสต์ครั้งแรก |
| `analytics_first_playback_logged` | boolean | false | บันทึกการเล่นครั้งแรก |
| `analytics_old_purchaser_logged` | boolean | false | บันทึกผู้ซื้อเก่า |
| `analytics_onboarding_logged` | boolean | false | บันทึกการ onboard |
| `analytics_permission_logged_` | boolean | false | บันทึกการอนุญาต |

### 4.3 ฐานข้อมูล SQLite (`subx_database.sqlite`)
ตารางหลัก (สรุปจาก strings ใน `libapp.so`):

| คอลัมน์ | ชนิด | Constraint |
|--------|------|-----------|
| `is_audio` | integer | CHECK (0 or 1) |
| `is_favourite` | integer | CHECK (0 or 1) |
| `sync_secondary_delay_with_primary` | integer | CHECK (0 or 1) |
| `video_fingerprint` | text | ส่วนหนึ่งของ UNIQUE constraint |
| `subtitle_file_hash` | text | ส่วนหนึ่งของ UNIQUE constraint |
| `cue_start_time_ms` | integer | ส่วนหนึ่งของ UNIQUE constraint |
| `cue_primary_text_hash` | text | ส่วนหนึ่งของ UNIQUE constraint |

UNIQUE: `(video_fingerprint, subtitle_file_hash, cue_start_time_ms, cue_primary_text_hash)`

### 4.4 รูปแบบการ Export (Export Formats)
| รูปแบบ | คลาส Dart | รายละเอียด |
|-------|-----------|-----------|
| SRT | `SubtitleExportFormat` | มาตรฐานซับไตเติลภาพยนตร์ |
| VTT | `SubtitleExportFormat` | Web Video Text Tracks |
| TXT | `SubtitleExportFormat` | ข้อความธรรมดา |
| PDF | `SubtitleExportFormat` | เอกสาร PDF พร้อมซับไตเติล |
| Anki | `AnkiExportResult`, `AnkiHelper` | การ์ดหน่วยความจำพร้อมคลิปเสียง |

---

## 5) ไฟล์อ้างอิงทั้งหมดใน `subx_decoded/`

### 5.1 ไฟล์หลักระดับราก
| Path | รายละเอียด |
|------|-----------|
| `/data/local/tmp/eta/work/subx_decoded/AndroidManifest.xml` | Manifest แอป (binary XML) |
| `/data/local/tmp/eta/work/subx_decoded/classes.dex` | Dalvik executable (หลักเป็น Flutter engine) |
| `/data/local/tmp/eta/work/subx_decoded/resources.arsc` | ทรัพยากรที่คอมไพล์แล้ว (strings, styles) |
| `/data/local/tmp/eta/work/subx_decoded/assets/` | ทรัพยากรทั้งหมด |
| `/data/local/tmp/eta/work/subx_decoded/lib/arm64-v8a/` | ไลบรีเรียลทีฟ (native libs) |
| `/data/local/tmp/eta/work/subx_decoded/res/xml/` | ไฟล์กำหนดค่า XML |
| `/data/local/tmp/eta/work/subx_decoded/res/layout/` | Layout XML |
| `/data/local/tmp/eta/work/subx_decoded/res/drawable/` | รูปภาพและ drawable |
| `/data/local/tmp/eta/work/subx_decoded/res/mipmap-*/` | ไอคอนแอป |
| `/data/local/tmp/eta/work/subx_decoded/META-INF/` | ลายเซ็นและข้อมูลเมตา |

### 5.2 ไฟล์ใน `res/xml/`
| Path | รายละเอียด |
|------|-----------|
| `backup_rules.xml` | กฎสำรองข้อมูล (sharedpref + subx_database.sqlite) |
| `data_extraction_rules.xml` | กฎดึงข้อมูลออก (sharedpref + database paths) |
| `file_paths.xml` | FileProvider paths (cache, files, share, image_provider) |
| `flutter_printing_file_paths.xml` | Path สำหรับ Flutter printing |
| `flutter_share_file_paths.xml` | Path สำหรับ Flutter share (share_plus) |
| `image_share_filepaths.xml` | Path สำหรับแชร์รูปภาพ |
| `locales_config.xml` | ภาษาที่รองรับ (34 ภาษา รวม th) |
| `rapid_response_client_defaults.xml` | ค่าเริ่มต้น Firebase Rapid Response |
| `Credit.txt` | เครดิตผู้ดัดแปลง (Mod By Hemant Singh) |
| `com_android_billingclient_phenotype.xml` | การกำหนดค่า billing client |

### 5.3 ไฟล์สำคัญใน `assets/`
| Path | รายละเอียด |
|------|-----------|
| `assets/El_a credit.xml` | เครดิต El_a |
| `assets/Modder_Hub_Msg` | ข้อความจาก Modder Hub |
| `assets/Modder_Hub_Title` | หัวข้อจาก Modder Hub |
| `assets/ads.txt` | ไฟล์โฆษณา |
| `assets/elamods.png` | รูปภาพ El_a Mods |
| `assets/flutter_assets/AssetManifest.bin` | Manifest ทรัพยากร Flutter |
| `assets/flutter_assets/FontManifest.json` | Manifest ฟอนต์ (Inter, MaterialIcons, Cupertino) |
| `assets/flutter_assets/NativeAssetsManifest.json` | Native assets (ว่างเปล่า) |
| `assets/flutter_assets/assets/models/silero_vad.onnx` | โมเดล VAD สำหรับ transcription |
| `assets/flutter_assets/assets/models/README.md` | คำอธิบายโมเดล ASR |
| `assets/flutter_assets/assets/videos/demo.*.srt` | ไฟล์ซับไตเติลตัวอย่าง 20+ ภาษา |
| `assets/flutter_assets/assets/videos/demo.mp4` | วิดีโอตัวอย่าง |
| `assets/flutter_assets/assets/yt_catalog/catalog.en.json` | คталогวิดีโอ YouTube (เวอร์ชัน 7) |
| `assets/flutter_assets/assets/yt_catalog/meta.en.json` | เมตาข้อมูล catalog |
| `assets/flutter_assets/assets/flags/*.png` | ธงชาติ 18 ประเทศ (รวม th) |
| `assets/flutter_assets/assets/fonts/Inter[opsz,wght].ttf` | ฟอนต์ Inter |
| `assets/flutter_assets/assets/fonts/NotoSansThai-Regular.ttf` | ฟอนต์ไทย |
| `assets/flutter_assets/assets/icons/*.svg` | ไอคอน SVG ต่าง ๆ |
| `assets/flutter_assets/assets/lottie/*.json` | แอนิเมชัน Lottie |

### 5.4 ไลบรีเรียลทีฟใน `lib/arm64-v8a/`
| Path | ขนาด | รายละเอียด |
|------|------|-----------|
| `libapp.so` | ~23 MB | ไลบรีเรียลทีฟหลักของแอป (Dart/Flutter code) |
| `libflutter.so` | ~11 MB | Flutter engine |
| `libmpv.so` | ~21 MB | MPV media player |
| `libavcodec.so` | ~23 MB | FFmpeg codec |
| `libavformat.so` | ~5 MB | FFmpeg format |
| `libavutil.so` | ~561 KB | FFmpeg utility |
| `libswresample.so` | ~72 KB | FFmpeg audio resample |
| `libswscale.so` | ~421 KB | FFmpeg video scale |
| `libffmpegkit.so` | ~464 KB | FFmpegKit wrapper |
| `libonnxruntime.so` | ~21 MB | ONNX Runtime (ML inference) |
| `libsherpa-onnx-c-api.so` | ~1.4 MB | Sherpa-ONNX C API |
| `libsherpa-onnx-cxx-api.so` | ~437 KB | Sherpa-ONNX C++ API |
| `libtranslate_jni.so` | ~16 MB | ไลบรีเรียลทีฟแปลภาษา |
| `libmediakitandroidhelper.so` | ~386 KB | MediaKit Android helper |
| `libdatastore_shared_counter.so` | ~85 B | DataStore shared counter |
| `libc++_shared.so` | ~1.3 MB | C++ shared runtime |
| `libavfilter.so` | ~5 MB | FFmpeg filter |
| `libavdevice.so` | ~55 KB | FFmpeg device |
| `El-a Mo-ds.so` | 85 B | ไฟล์ modder (ขนาดเล็กมาก อาจเป็น placeholder) |

### 5.5 โฟลเดอร์ Dart package (ใน `libapp.so` strings)
| Package Path | รายละเอียด |
|-------------|-----------|
| `package:subx_player/models/cached_subtitle_info.dart` | ข้อมูลซับไตเติลที่แคช |
| `package:subx_player/models/cached_subtitle_url.dart` | URL ซับไตเติลที่แคช |
| `package:subx_player/providers/cached_subtitles_provider.dart` | Provider จัดการซับไตเติลแคช |
| `package:subx_player/providers/embedded_subtitle_cache_provider.dart` | Provider แคชซับไตเติลฝัง |
| `package:subx_player/providers/embedded_subtitle_harvest_provider.dart` | Provider ดึงซับไตเติลฝัง |
| `package:subx_player/services/embedded_subtitle_cache_service.dart` | Service แคชซับไตเติลฝัง |
| `package:subx_player/ui/widgets/sheets/cached_subtitles_dialog.dart` | Dialog จัดการซับไตเติลแคช |
| `package:subx_player/ui/widgets/sheets/subtitle_color_palette.dart` | เลือกสีซับไตเติล |
| `package:subx_player/ui/widgets/sheets/subtitle_export_format_picker_dialog.dart` | เลือกรูปแบบส่งออก |
| `package:subx_player/utils/adaptive_subtitle_positioning.dart` | ปรับตำแหน่งซับไตเติล |
| `package:subx_player/ui/screens/home_screen.dart` | หน้าแรก |
| `package:subx_player/ui/screens/player_screen.dart` | หน้าปรับเล่น |
| `package:subx_player/ui/screens/settings_screen.dart` | หน้าตั้งค่า |

---

## 📊 สรุปออปชันที่เก็บได้ทั้งหมด

### รายการออปชันหลัก (ตัวเลือกที่ผู้ใช้กำหนดได้)

**การตั้งค่าซับไตเติล:**
- ภาษาซับไตเติลหลัก / รอง
- โหมดレイเอาต์ซับคู่ (above / below)
- ตำแหน่งซับไตเติลแบบปรับอัตโนมัติ
- ขนาดฟอนต์ (เช่น 42px), สีตัวอักษร, สีพื้นหลัง
- เงาข้อความ, เส้นขีด (decoration)
- ฟอนต์ (ระบบ/กำหนดเอง)
- ซิงก์หน่วงเวลาซับรองกับหลัก
- ซับไตเติลฝัง (embedded) / ซับภายนอก / ซับแคช
- ส่งออกรูปแบบ SRT / VTT / TXT / PDF / Anki

**การตั้งค่า Transcribe:**
- โมเดล Whisper (base / base.en / small)
- VAD Engine (Silero VAD / TenVad)
- โหมดเครื่องเสียง (AudioEngineMode)
- Cohere Transcribe (ทางเลือก)
- ดาวน์โหลดโมเดลออฟไลน์

**การตั้งค่า TTS:**
- เสียง TTS (BilingualTtsVoice)
- การตั้งค่า TTS (BilingualTtsSettings)
- แชร์เสียงซับไตเติล

**การตั้งค่าผู้เล่น:**
- ความเร็วเล่นเริ่มต้น
- อัตราส่วนหน้าจอเริ่มต้น
- ทิศทางหน้าจอเริ่มต้น
- Equalizer เปิด/ปิด
- หยุดอัตโนมัติ + ระยะเวลา
- แตะสองครั้งเพื่อข้ามซับไตเติล

**การตั้งค่าระบบ:**
- ภาษาเสียงที่ต้องการ
- ภาษาต้นทาง/ปลายทางสำหรับแปล
- โหมดพรีเมียม (SubX+)
- ส่งออกไปยัง Anki

---

**หมายเหตุ:** การแตกไฟล์ครั้งนี้ใช้ `unzip` เนื่องจาก `apktool.jar` ต้องการ Java ซึ่งไม่พร้อมในสภาพแวดล้อม Android shell ปัจจุบัน ไฟล์ XML บางไฟล์ (เช่น `AndroidManifest.xml`, `resources.arsc`) อยู่ในรูปแบบ binary และอ่านค่าได้เฉพาะผ่าน `strings` เท่านั้น หากต้องการถอด smali หรือ resource แบบสมบูรณ์ ควรใช้ apktool บนเครื่องที่มี Java ติดตั้ง

---

## 6) VAD + Sherpa-ONNX Pipeline (Transcribe Engine)
(ขยายจากส่วน 2 ระบบ Transcribe)

### 6.1 องค์ประกอบหลักของ Pipeline
| องค์ประกอบ | ไฟล์ต้นทาง (Java) | Path ใน subx_studio | หน้าที่ |
|-------------|---------------------|---------------------|--------|
| **AudioDecoder** | `AudioDecoder.java` | `src/transcribe/AudioDecoder.java` | ถอดรหัสเสียงจากไฟล์วิดีโอ/เสียง เป็น PCM สำหรับส่งเข้าประมวลผล VAD/ASR |
| **ModelManager** | `ModelManager.java` | `src/transcribe/ModelManager.java` | จัดการโหลด/ดาวน์โหลด/แคชโมเดล ASR (Whisper, SenseVoice) จากเซิร์ฟเวอร์กลาง |
| **SenseVoiceEngine** | `SenseVoiceEngine.java` | `src/transcribe/SenseVoiceEngine.java` | Engine หลักสำหรับการถอดเสียงเป็นข้อความ รองรับหลายภาษารวมถึง CJK |
| **EngineHolder** | `EngineHolder.java` | `src/transcribe/EngineHolder.java` | ถือ instance ของ engine ที่กำลังทำงาน จัดการวงจรชีวิต (init / release) |
| **Pipeline** | `Pipeline.java` | `src/transcribe/Pipeline.java` | ควบคุมขั้นตอนต้นจนปลาย: แยกเสียง → VAD → ASR → สร้างไฟล์ซับ |
| **SrtFile** | `SrtFile.java` | `src/transcribe/SrtFile.java` | อ่าน/เขียนไฟล์ซับไตเติลรูปแบบ SRT |

### 6.2 VAD Models (Voice Activity Detection)
| โมเดล | Path จริง | ขนาด | แหล่งที่มา | หมายเหตุ |
|-------|-----------|-------|-----------|---------|
| **Silero VAD** | `assets/flutter_assets/assets/models/silero_vad.onnx` (subx_decoded) | 643,854 bytes (~629 KB) | subx_decoded APK | ใช้สำหรับ pre-segment เสียงก่อนส่งให้ Whisper แยกเฉพาะส่วนที่มีเสียงพูด |
| **Silero VAD** | `app/src/main/assets/models/silero_vad.onnx` (subx-subtitle-tool) | 643,854 bytes (~629 KB) | subx-subtitle-tool | โมเดลเดียวกัน ใช้ในโครงสร้าง Java ต้นฉบับ |
| **TenVad** | (참조จาก `libapp.so` strings) | — | subx_decoded APK | VAD สำรอง/เสริม สำหรับกรณี Silero VAD ไม่พร้อมใช้งาน |

### 6.3 ASR Models (Speech-to-Text)
| โมเดล | Encoder | Decoder | Tokens | Base URL | แหล่งข้อมูล |
|-------|---------|---------|--------|----------|------------|
| Whisper Base | `base-encoder.int8.onnx` | `base-decoder.int8.onnx` | `base-tokens.txt` | `https://catalog.subx.app/asr_models/v1/whisper_base/` | `libapp.so` strings |
| Whisper Base EN | `base.en-encoder.int8.onnx` | `base.en-decoder.int8.onnx` | `base.en-tokens.txt` | `https://catalog.subx.app/asr_models/v1/whisper_base_en/` | `libapp.so` strings |
| Whisper Small | `small-encoder.int8.onnx` | `small-decoder.int8.onnx` | `small-tokens.txt` | `https://catalog.subx.app/asr_models/v1/whisper_small/` | `libapp.so` strings |
| SenseVoice-CJK | (ผ่าน `SenseVoiceEngine.java`) | — | — | — | `src/transcribe/SenseVoiceEngine.java` |

### 6.4 Native Libs ที่เกี่ยวข้องกับ Pipeline
| ไลบรารี | Path (subx_decoded) | ขนาด | Role |
|---------|---------------------|-------|------|
| `libonnxruntime.so` | `lib/arm64-v8a/libonnxruntime.so` | ~20.7 MB | ONNX Runtime รันโมเดล Whisper / SenseVoice / VAD |
| `libsherpa-onnx-c-api.so` | `lib/arm64-v8a/libsherpa-onnx-c-api.so` | ~4.2 MB | Sherpa-ONNX C API สำหรับควบคุม ASR pipeline |
| `libsherpa-onnx-cxx-api.so` | `lib/arm64-v8a/libsherpa-onnx-cxx-api.so` | ~428 KB | Sherpa-ONNX C++ API |
| `libtranslate_jni.so` | `lib/arm64-v8a/libtranslate_jni.so` | ~15.6 MB | Translation JNI (สำหรับแปลซับหลังถอดเสียง) |

### 6.5 ForegroundService (การทำงานเบื้องหลัง)
- `CastForegroundService` — บริการเบื้องหลังสำหรับการถอดเสียงต่อเนื่อง แม้แอปจะอยู่ใน background
- `TaskRemovalBridgeService` — จัดการเมื่อแอปถูกลบออกจาก recent apps
- การทำงานขั้นตอน: แยกแทร็กเสียงด้วย FFmpeg → ส่งผ่าน Silero VAD → ตรวจจับ segments ที่มีเสียงพูด → ส่งเข้า Whisper/SenseVoice Encoder+Decoder → ได้ข้อความเป็นซับไตเติล → แคชใน SQLite / ไฟล์แคช

---

## 7) ระบบแปล (Translation System)
(ขยายจากส่วน 4 ระบบ Settings & Preferences)

### 7.1 องค์ประกอบหลัก (Java Source)
| ไฟล์ | Path ใน subx_studio | หน้าที่ |
|------|---------------------|--------|
| **Translator** | `src/translator/Translator.java` | ควบคุมการแปลซับไตเติล จัดการคิวแปล และเรียกใช้ API |
| **QwenClient** | `src/translator/QwenClient.java` | Client สำหรับเรียก Qwen API (Multi-API key rotation) |
| **QwenSettingsActivity** | `src/translator/QwenSettingsActivity.java` | หน้าตั้งค่า Qwen API key, endpoint, โมเดล |
| **ThaiNaturalizer** | `src/translator/ThaiNaturalizer.java` | ปรับข้อความภาษาไทยให้เป็นธรรมชาติหลังแปล (คำศัพท์, โครงสร้างประโยค) |
| **Prefs** | `src/translator/Prefs.java` | จัดการ SharedPreferences สำหรับการตั้งค่าแปล (API key, ภาษาเป้าหมาย ฯลฯ) |
| **MainActivity** | `src/translator/MainActivity.java` | Entry point ของแอป (หากแยกโมดูลแปลออกมาใช้งานเดี่ยว) |

### 7.2 Multi-API Key Rotation & Resume Checkpoint (สเปก)
| คุณสมบัติ | รายละเอียด |
|-----------|-----------|
| **API Key Rotation** | รองรับหลาย API key สำหรับ Qwen / ML Kit หมุนเวียนใช้เมื่อ key หนึ่งหมดโควตาหรือเกิด rate limit |
| **Resume Checkpoint** | บันทึกจุดหยุดล่าสุดของการแปล (subtitle index / timestamp) เพื่อกลับมาแปลต่อได้เมื่อการเชื่อมต่อขัดข้อง |
| **ค่า default** | ภาษาปลายทางเริ่มต้น: ภาษาไทย (`th`) |
| **แหล่งแปล** | Qwen (หลัก), ML Kit (สำรอง), ThaiNaturalizer (ปรับหลังแปลภาษาไทย) |

### 7.3 ภาษาที่รองรับ (จาก `locales_config.xml`)
34 ภาษา รวมถึง: ar, bn, cs, da, de, el, en, es, fi, fil, fr, hi, hu, id, it, ja, ko, ms, nb, nl, pl, pt-BR, pt-PT, ro, ru, sv, th, tr, uk, ur, vi, zh-Hans, zh-Hant

---

## 8) ระบบจัดการซับและสไตล์จาก 4.6.1 (Subtitle Management & Styling)
(รวมจากส่วน 3 ระบบ Subtitle & Styling)

### 8.1 รูปแบบไฟล์ที่รองรับ
| รูปแบบ | รายละเอียด | ไฟล์อ้างอิง |
|--------|-----------|-------------|
| **SRT** | รูปหลัก รองรับทั้งฝังและภายนอก | `assets/flutter_assets/assets/videos/demo.en.srt`, `-c:s srt -f srt` |
| **VTT** | WebVTT รองรับนำเข้าและส่งออก | `libapp.so` strings ("from VTT file") |
| **TXT** | ข้อความธรรมดา ส่งออกได้ | `como SRT, VTT, TXT o PDF` |
| **PDF** | ส่งออกเป็นไฟล์ PDF | `libapp.so` strings |
| **ASS/SSA** | รูปแบบซับไตเติลขั้นสูง (regex `cached_.+\\.(srt\|ass\|ssa\|vtt)$`) | `libapp.so` strings |
| **Embedded** | ซับไตเติลที่ฝังในคอนเทนเนอร์วิดีโอ (ผ่าน FFmpeg/mpv) | `Embedded subtitle codec is unsupported by FFmpeg build` |

### 8.2 สไตล์ซับไตเติลที่ปรับแต่งได้
| ออปชัน | ค่าเริ่มต้น / ตัวอย่าง | คำอธิบาย |
|--------|----------------------|-----------|
| **สีตัวอักษร** | `#ffffff`, `#FFFF00` | สีฟอนต์ซับไตเติล |
| **สีพื้นหลัง** | `rgba(0, 0, 0, ...)`, `transparent` | พื้นหลังซับไตเติล |
| **ฟอนต์** | `Arial, Helvetica, sans-serif`, `Roboto, Arial, Helvetica, sans-serif` | Font family |
| **ขนาดฟอนต์** | `42px` | ขนาดตัวอักษรซับไตเติล |
| **น้ำหนักฟอนต์** | `bold`, `normal` | Bold / Normal |
| **เงาข้อความ** | `1px 1px 2px rgba(0, 0, 0, 0.9)` | Text shadow |
| **ขอบ/เส้นขีด** | `decorationColor`, `decorationStyle`, `decorationThickness` | เส้นขีดใต้ข้อความ |
| **ตำแหน่ง** | Adaptive positioning (controls hidden/visible), stacked block position | ปรับตำแหน่งตามสถานะควบคุม |
| **เลื่อนเวลา ±ms** | `sync_secondary_delay_with_primary` (0/1 ใน DB) | หน่วงเวลาซับรองเทียบกับหลัก |
| **ซับคู่ (Dual)** | Primary + Secondary, `cast_dual_subtitle_above`, `cast_dual_subtitle_below` | ซับไตเติลคู่ (หลัก+รอง) |
| **ดึงซับฝัง** | `EmbeddedSubtitleHarvestService`, `EmbeddedSubtitleCacheService` | ดึงซับไตเติลที่ฝังในไฟล์วิดีโอ |

### 8.3 ตำแหน่งซับไตเติล (Adaptive Subtitle Positioning)
| โหมด | ตำแหน่ง |
|------|---------|
| Primary (controls hidden) | ปรับตามสถานะซ่อนการควบคุม |
| Primary (controls visible) | ปรับตามสถานะแสดงการควบคุม |
| Primary (non-adaptive) | ตำแหน่งคงที่ |
| Secondary (controls hidden) | ซับรองเมื่อซ่อนควบคุม |
| Secondary (controls visible) | ซับรองเมื่อแสดงควบคุม |
| Stacked block (controls hidden) | วางซ้อนเป็นก้อนเมื่อซ่อนควบคุม |
| Stacked block (controls visible) | วางซ้อนเป็นก้อนเมื่อแสดงควบคุม |

### 8.4 คลาสที่เกี่ยวข้องกับซับไตเติล
| คลาส | Dart Path | หน้าที่ |
|-------|-----------|--------|
| CachedSubtitleInfo | `package:subx_player/models/cached_subtitle_info.dart` | ข้อมูลซับไตเติลที่แคช |
| CachedSubtitleUrl | `package:subx_player/models/cached_subtitle_url.dart` | URL ของซับไตเติลที่แคช |
| CachedSubtitlesDialog | `package:subx_player/ui/widgets/sheets/cached_subtitles_dialog.dart` | dialog จัดการซับไตเติลแคช |
| SubtitleColorPalette | `package:subx_player/ui/widgets/sheets/subtitle_color_palette.dart` | เลือกสีซับไตเติล |
| SubtitleExportFormat | `package:subx_player/...` | รูปแบบส่งออกซับไตเติล (SRT/VTT/TXT/PDF/Anki) |
| AdaptiveSubtitlePositioning | `package:subx_player/utils/adaptive_subtitle_positioning.dart` | ปรับตำแหน่งซับไตเติล |

---

## 9) รายการปุ่มและหน้าจอทั้งหมด 3 หน้า (ไม่รวม Video Player)
(เฉพาะ Home / Editor & Export / Settings)

### 9.1 หน้าจอที่ 1: Home Screen
| ปุ่ม/องค์ประกอบ | หน้าที่ |
|------------------|--------|
| รายการวิดีโอ / ไลบรารี | แสดงวิดีโอทั้งหมดในเครื่อง |
| ปุ่มเลือกวิดีโอ | เข้าไปยังหน้าปรับเล่น (ถูกตัดออกใน subx_studio) |
| ปุ่มนำเข้าไฟล์ซับ | เลือกไฟล์ .srt / .vtt จากภายนอก |
| ปุ่มสร้างซับอัตโนมัติ (Transcribe) | เริ่มต้นการถอดเสียงจากไฟล์เสียง |
| ปุ่มการตั้งค่า | เข้าไปยัง Settings Screen |
| ปุ่มจัดการซับแคช | เปิด Cached Subtitles Dialog |

### 9.2 หน้าจอที่ 2: Editor & Export Screen
| ปุ่ม/องค์ประกอบ | หน้าที่ |
|------------------|--------|
| แก้ไขข้อความซับ | แก้ไขเนื้อหาซับไตเติลทีละบรรทัด |
| ปรับเวลาเริ่ม/สิ้นสุด | เลื่อนเวลาซับ ±ms |
| เลือกรูปแบบส่งออก | SRT / VTT / TXT / PDF / Anki |
| ปุ่มส่งออก (Export) | บันทึกไฟล์ซับที่แก้ไขแล้ว |
| ปุ่มส่งออกไปยัง Anki | สร้างการ์ดหน่วยความจำจากซับไตเติล |
| ปุ่มแปลซับ | เรียกใช้ QwenClient / ML Kit / ThaiNaturalizer |
| ปุ่มซิงก์เวลา | ซิงก์ซับรองกับซับหลัก |

### 9.3 หน้าจอที่ 3: Settings Screen
| ปุ่ม/องค์ประกอบ | หน้าที่ |
|------------------|--------|
| ภาษาซับไตเติลหลัก / รอง | เลือกภาษาสำหรับซับไตเติล |
| โหมดเครื่องเสียง (AudioEngineMode) | เลือกโหมดประมวลผลเสียง |
| VAD Engine (Silero / TenVad) | เลือกเอนจินตรวจจับเสียงพูด |
| โมเดล Whisper (base / base.en / small) | เลือกขนาดโมเดล ASR |
| ความเร็วเล่นเริ่มต้น | ตั้งค่า playback speed เริ่มต้น |
| Equalizer เปิด/ปิด | เปิดใช้งานปรับแต่งเสียง |
| API Key (Qwen) | กรอกคีย์สำหรับการแปลด้วย Qwen |
| ภาษาเป้าหมายสำหรับแปล | เลือกภาษาปลายทาง (default: ไทย) |
| Auto-pause + ระยะเวลา | หยุดเล่นอัตโนมัติเมื่อไม่มีการโต้ตอบ |
| แตะสองครั้งเพื่อข้ามซับ | เปิด/ปิดท่าทางสัมผัสข้ามซับไตเติล |

---

## 10) โครงสร้าง SQLite Cache & SharedPreferences
(รวมจากส่วน 4 ระบบ Settings & Preferences)

### 10.1 SharedPreferences / DataStore (คีย์สำคัญ)
| คีย์ | ชนิด | ค่าเริ่มต้น | คำอธิบาย |
|------|------|-----------|-----------|
| `advanced_subtitle_features` | boolean | false | เปิดฟีเจอร์ซับไตเติลขั้นสูง |
| `audio_engine_mode` | string/enum | — | โหมดเครื่องเสียง |
| `auto_pause` | boolean | — | หยุดอัตโนมัติเมื่อหยุดมอง |
| `auto_pause_duration` | int | — | ระยะเวลาก่อนหยุดอัตโนมัติ (ms) |
| `bookmark_subtitle_export` | boolean | — | ส่งออกรอยบุ๊คมาร์กเป็นซับไตเติล |
| `default_aspect_ratio` | string | — | อัตราส่วนหน้าจอเริ่มต้น |
| `default_orientation` | string | — | ทิศทางหน้าจอเริ่มต้น |
| `default_playback_speed` | float | 1.0 | ความเร็วเล่นเริ่มต้น |
| `double_tap_subtitle_seek` | boolean | — | แตะสองครั้งเพื่อข้ามซับไตเติล |
| `equalizer_enable_switch` | boolean | false | เปิดใช้งาน equalizer |
| `is_first_cast` | boolean | false | เป็นการคาสต์ครั้งแรกหรือไม่ |
| `last_position_ms` | long | 0 | ตำแหน่งเล่นล่าสุด (มิลลิวินาที) |
| `settings_primary_subtitle_language_row` | string | — | ภาษาซับไตเติลหลัก |
| `settings_secondary_subtitle_language_row` | string | — | ภาษาซับไตเติลรอง |
| `share_subtitle_audio` | boolean | — | แชร์เสียงซับไตเติล |
| `tenVad` | boolean | false | ใช้ TenVad เป็น VAD |

### 10.2 SQLite Database (`subx_database.sqlite`)
ตารางและคอลัมน์หลัก (สรุปจาก strings ใน `libapp.so`):

| คอลัมน์ | ชนิด | Constraint |
|--------|------|-----------|
| `is_audio` | integer | CHECK (0 or 1) |
| `is_favourite` | integer | CHECK (0 or 1) |
| `sync_secondary_delay_with_primary` | integer | CHECK (0 or 1) |
| `video_fingerprint` | text | ส่วนหนึ่งของ UNIQUE constraint |
| `subtitle_file_hash` | text | ส่วนหนึ่งของ UNIQUE constraint |
| `cue_start_time_ms` | integer | ส่วนหนึ่งของ UNIQUE constraint |
| `cue_primary_text_hash` | text | ส่วนหนึ่งของ UNIQUE constraint |

UNIQUE: `(video_fingerprint, subtitle_file_hash, cue_start_time_ms, cue_primary_text_hash)`

ไฟล์ฐานข้อมูลที่เกี่ยวข้อง:
- `subx_database.sqlite` — ฐานข้อมูลหลัก
- `subx_database.sqlite-journal` — ไฟล์ journal สำหรับ transaction
- `subx_database.sqlite-shm` — Shared memory (WAL mode)
- `subx_database.sqlite-wal` — Write-ahead log (WAL mode)

กฎการสำรองข้อมูล (จาก `res/xml/backup_rules.xml`): สำรอง `sharedpref` และ `subx_database.sqlite` รวมทุก journal/wal/shm

---

**เอกสารฉบับนี้จัดทำขึ้นสำหรับโครงการวิศวกรรมย้อนกลับและวิจัยความมั่นคงปลอดภัยในสภาพแวดล้อมทดสอบในเครื่องเท่านั้น**