# SubX Studio (Android Java + Material 3 XML)

All-in-One **Transcribe & Subtitle Studio** (no Video Player) built with **Java 17 + Material 3 XML Views** so it integrates directly with your existing `subx-subtitle-tool` Java modules (`AudioDecoder`, `SenseVoiceEngine`, `EngineHolder`, `Pipeline`, `QwenClient`, `ThaiNaturalizer`, `Translator`).

## Screens Included
1. **Transcribe & Jobs (`TranscribeFragment`)** — SAF file picker, Audio Track / Embedded Sub extraction trigger, ASR Engine selector (`SenseVoice-CJK` / `Whisper` / `Groq Whisper`), Source Language, 4-stage Pipeline monitor (`Decode -> VAD -> ASR -> Translate`) with `Start / Pause / Cancel`, and SQLite Job History + Checkpoint resume.
2. **Subtitle Editor & Export (`EditorFragment`)** — `Original / Thai / Dual` view switcher, Time Shift (`-500ms`, `-100ms`, `+100ms`, `+500ms`) with Secondary Sync toggle, Live Style Preview, and real `.srt` / `.vtt` (with CSS `STYLE`) / `.txt` export.
3. **Settings (`SettingsFragment`)** — VAD & Sherpa-ONNX tuning (`vad_t`), Translation config (Multi-API Key Rotation, `ThaiNaturalizer`, Auto-Resume Checkpoint, Test Connection).
