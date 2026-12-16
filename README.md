# SubX Studio (Android Java + Material 3 XML)

All-in-One **Transcribe & Subtitle Studio** (no Video Player) built with **Java 17 + Material 3 XML Views**.

## Features Ready Out of the Box
1. **Transcribe & Jobs (`TranscribeFragment`)** — SAF file picker, Track Picker, ASR Engine selector (`SenseVoice-CJK` / `Whisper` / `Groq Whisper`), Source Language, 4-stage Pipeline progress, SQLite Job History + Checkpoint cache.
2. **Subtitle Editor & Export (`EditorFragment`)** — Time Shift (`-500ms`, `-100ms`, `+100ms`, `+500ms`), Dual Subtitle Sync toggle, Live Style Preview, and real `.srt` / `.vtt` (with CSS `STYLE`) / `.txt` export.
3. **Settings (`SettingsFragment`)** — Separate Multi-API Key storage per provider (**Qwen DashScope**, **Groq**, **Gemini**, **OpenAI-Compatible**), custom Base URL & Model Name, real HTTP Test Connection (`LlmApiClient`), VAD (`vad_t`, `min_silence_ms`, `max_segment_sec`, CPU threads), Batch Size, Context lines, `ThaiNaturalizer`, and `Auto-Resume Checkpoint`.
