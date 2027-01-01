package com.subx.studio.v2;

import android.content.Context;
import android.media.MediaCodec;
import android.media.MediaExtractor;
import android.media.MediaFormat;
import android.media.MediaMuxer;
import android.net.Uri;

import com.subx.studio.model.SubtitleCue;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.BufferedInputStream;
import java.io.ByteArrayOutputStream;
import java.io.DataOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * ถอดเสียงความเร็วสูงด้วย Groq Whisper Turbo พร้อมระบบหั่นเสียงอัตโนมัติ (ท่อนละ 15 นาที / < 20MB)
 * รองรับวิดีโอยาว 1-2 ชั่วโมงโดยไม่ติดข้อจำกัดขนาดไฟล์ 25MB และต่อ Timestamp ให้อัตโนมัติ
 */
public class GroqCloudAsrClient {

    private static volatile String activeCloudAsrUrl = "";
    private static volatile String activeCloudAsrModel = "";

    public interface ChunkCallback {
        void onChunkProgress(int chunkIdx, int totalChunks);
    }

    public static class AudioChunk {
        File file;
        long offsetMs;
        AudioChunk(File f, long off) { this.file = f; this.offsetMs = off; }
    }

    public static List<SubtitleCue> transcribe(
            Context ctx,
            Uri mediaUri,
            String apiKeysCsv,
            String lang,
            AtomicBoolean cancelled,
            ChunkCallback cb
    ) throws Exception {
        String _customUrl = "";
        String _customKey = "";
        String _customModel = "";
        try {
            V2Store _st = V2Store.get(ctx);
            if (_st.cloudAsrUrl != null) _customUrl = _st.cloudAsrUrl.trim();
            if (_st.cloudAsrKey != null) _customKey = _st.cloudAsrKey.trim();
            if (_st.cloudAsrModel != null) _customModel = _st.cloudAsrModel.trim();
        } catch (Exception ignored) {}
        activeCloudAsrUrl = _customUrl;
        activeCloudAsrModel = _customModel;
        if (!activeCloudAsrUrl.isEmpty()) { apiKeysCsv = !_customKey.isEmpty() ? _customKey : "subx-aws"; }
        String[] keys = apiKeysCsv.split(",");
        List<AudioChunk> chunks = extractAudioChunks(ctx, mediaUri, 15 * 60 * 1_000_000L); // ท่อนละ 15 นาที
        List<SubtitleCue> allCues = new ArrayList<>();
        try {
            for (int i = 0; i < chunks.size() && !cancelled.get(); i++) {
                if (cb != null) cb.onChunkProgress(i + 1, chunks.size());
                AudioChunk ch = chunks.get(i);
                List<SubtitleCue> part = callWithKeyRotation(ch.file, keys, lang, ch.offsetMs);
                allCues.addAll(part);
            }
            // indexed by list order
            return allCues;
        } finally {
            for (AudioChunk ch : chunks) {
                if (ch.file != null && ch.file.exists()) ch.file.delete();
            }
        }
    }

    public static List<AudioChunk> extractAudioChunks(Context ctx, Uri uri, long maxChunkUs) throws Exception {
        List<AudioChunk> chunks = new ArrayList<>();
        MediaExtractor ex = new MediaExtractor();
        try {
            ex.setDataSource(ctx, uri, null);
            int aTrack = -1;
            String mime = "";
            for (int i = 0; i < ex.getTrackCount(); i++) {
                String m = ex.getTrackFormat(i).getString(MediaFormat.KEY_MIME);
                if (m != null && m.startsWith("audio/")) { aTrack = i; mime = m; break; }
            }
            if (aTrack < 0) throw new IllegalStateException("ไม่พบแทร็กเสียงในไฟล์");

            // ถ้าเป็นไฟล์ MP3/WAV ขนาดเล็กกว่า 22MB ส่งตรงได้เลยไม่ต้องหั่น
            if (mime.contains("mpeg") || mime.contains("mp3") || mime.contains("wav")) {
                File rawOut = new File(ctx.getCacheDir(), "subx_raw_" + System.currentTimeMillis() + ".mp3");
                try (InputStream is = ctx.getContentResolver().openInputStream(uri);
                     FileOutputStream fos = new FileOutputStream(rawOut)) {
                    byte[] buf = new byte[65536]; int n;
                    while ((n = is.read(buf)) > 0) fos.write(buf, 0, n);
                }
                if (rawOut.length() <= 23L * 1024L * 1024L) {
                    chunks.add(new AudioChunk(rawOut, 0L));
                    return chunks;
                }
                rawOut.delete();
                throw new IllegalStateException("ไฟล์ MP3 ใหญ่กว่า 23MB (สลับไปใช้ SenseVoice Offline อัตโนมัติ)");
            }

            ex.selectTrack(aTrack);
            MediaFormat fmt = ex.getTrackFormat(aTrack);
            ByteBuffer buf = ByteBuffer.allocate(256 * 1024);
            MediaCodec.BufferInfo info = new MediaCodec.BufferInfo();

            MediaMuxer mux = null;
            int muxTrack = -1;
            long chunkStartUs = -1;
            long chunkBytes = 0;
            final long maxChunkBytes = 20L * 1024L * 1024L;
            File currentFile = null;

            try {
                while (true) {
                    int sz = ex.readSampleData(buf, 0);
                    if (sz < 0) break;
                    long sampleUs = ex.getSampleTime();

                    boolean needNewChunk = (mux == null)
                        || (sampleUs - chunkStartUs >= maxChunkUs)
                        || (chunkBytes + sz >= maxChunkBytes);

                    if (needNewChunk) {
                        if (mux != null) {
                            mux.stop(); mux.release(); mux = null;
                            chunks.add(new AudioChunk(currentFile, chunkStartUs / 1000L));
                        }
                        chunkStartUs = Math.max(0L, sampleUs);
                        chunkBytes = 0;
                        currentFile = new File(ctx.getCacheDir(), "subx_ch_" + chunks.size() + "_" + System.currentTimeMillis() + ".m4a");
                        mux = new MediaMuxer(currentFile.getAbsolutePath(), MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4);
                        muxTrack = mux.addTrack(fmt);
                        mux.start();
                    }

                    info.offset = 0;
                    info.size = sz;
                    info.presentationTimeUs = Math.max(0L, sampleUs - chunkStartUs);
                    int sampleFlags = ex.getSampleFlags();
                    info.flags = 0;
                    if ((sampleFlags & MediaExtractor.SAMPLE_FLAG_SYNC) != 0) {
                        info.flags |= MediaCodec.BUFFER_FLAG_KEY_FRAME;
                    }
                    if ((sampleFlags & MediaExtractor.SAMPLE_FLAG_PARTIAL_FRAME) != 0) {
                        info.flags |= MediaCodec.BUFFER_FLAG_PARTIAL_FRAME;
                    }
                    mux.writeSampleData(muxTrack, buf, info);
                    chunkBytes += sz;
                    ex.advance();
                }
                if (mux != null) {
                    mux.stop(); mux.release(); mux = null;
                    chunks.add(new AudioChunk(currentFile, chunkStartUs / 1000L));
                }
            } finally {
                try { if (mux != null) { mux.stop(); mux.release(); } } catch (Exception ignored) {}
            }
            return chunks;
        } finally {
            try { ex.release(); } catch (Exception ignored) {}
        }
    }

    private static List<SubtitleCue> callWithKeyRotation(File audioFile, String[] keys, String lang, long offsetMs) throws Exception {
        Exception lastErr = null;
        for (String rawKey : keys) {
            String key = rawKey.trim();
            if (key.isEmpty()) continue;
            try {
                return callGroqWhisper(audioFile, key, lang, offsetMs);
            } catch (Exception e) { lastErr = e; }
        }
        throw (lastErr != null ? lastErr : new IllegalStateException("ไม่มี Groq API Key ที่ใช้งานได้"));
    }

    private static List<SubtitleCue> callGroqWhisper(File audioFile, String apiKey, String lang, long offsetMs) throws Exception {
        String boundary = "----SubXBoundary" + System.currentTimeMillis();
        HttpURLConnection conn = (HttpURLConnection) new URL((!activeCloudAsrUrl.isEmpty() ? activeCloudAsrUrl : "https://api.groq.com/openai/v1/audio/transcriptions")).openConnection();
        conn.setRequestMethod("POST");
        conn.setDoOutput(true);
        conn.setConnectTimeout(30_000);
        conn.setReadTimeout(!activeCloudAsrUrl.isEmpty() ? 300_000 : 90_000);
        conn.setRequestProperty("Authorization", "Bearer " + apiKey);
        conn.setRequestProperty("Content-Type", "multipart/form-data; boundary=" + boundary);

        try (DataOutputStream dos = new DataOutputStream(conn.getOutputStream())) {
            writeFormField(dos, boundary, "model", (!activeCloudAsrUrl.isEmpty() && !activeCloudAsrModel.isEmpty() ? activeCloudAsrModel : "whisper-large-v3-turbo"));
            writeFormField(dos, boundary, "response_format", activeCloudAsrUrl.isEmpty() ? "verbose_json" : "srt");
            if (lang != null && !lang.isEmpty() && !"auto".equalsIgnoreCase(lang)) {
                writeFormField(dos, boundary, "language", lang);
            }
            dos.writeBytes("--" + boundary + "\r\n");
            dos.writeBytes("Content-Disposition: form-data; name=\"file\"; filename=\"" + audioFile.getName() + "\"\r\n");
            dos.writeBytes("Content-Type: application/octet-stream\r\n\r\n");
            try (FileInputStream fis = new FileInputStream(audioFile)) {
                byte[] buf = new byte[32768]; int n;
                while ((n = fis.read(buf)) > 0) dos.write(buf, 0, n);
            }
            dos.writeBytes("\r\n--" + boundary + "--\r\n");
            dos.flush();
        }

        int code = conn.getResponseCode();
        String body = readStream(code >= 200 && code < 300 ? conn.getInputStream() : conn.getErrorStream());
        if (code < 200 || code >= 300) throw new IllegalStateException("Groq ASR HTTP " + code + ": " + body);

        List<SubtitleCue> cues = new ArrayList<>();
        String trimmed = body == null ? "" : body.trim();

        // OpenAI-compatible SenseVoice servers may return SRT text or JSON.
        if (trimmed.contains("-->") && !trimmed.startsWith("{")) {
            List<SubtitleCue> parsed = V2Store.parseSrt(trimmed);
            int idx = 1;
            for (SubtitleCue cue : parsed) {
                cue.cueId = idx++;
                cue.startMs += offsetMs;
                cue.endMs += offsetMs;
                cues.add(cue);
            }
            return cues;
        }

        JSONObject obj = new JSONObject(trimmed);
        JSONArray segs = obj.optJSONArray("segments");
        if (segs == null) segs = obj.optJSONArray("utterances");
        if (segs != null) {
            int idx = 1;
            for (int i = 0; i < segs.length(); i++) {
                JSONObject segment = segs.optJSONObject(i);
                if (segment == null) continue;
                long st = offsetMs + (long) (segment.optDouble("start", 0) * 1000.0);
                long en = offsetMs + (long) (segment.optDouble("end", (st - offsetMs) / 1000.0 + 2.0) * 1000.0);
                String txt = segment.optString("text", segment.optString("transcript", "")).trim();
                if (!txt.isEmpty() && en > st) cues.add(new SubtitleCue(idx++, st, en, txt, ""));
            }
        }
        if (cues.isEmpty()) {
            String text = obj.optString("text", obj.optString("transcript", "")).trim();
            if (text.contains("-->")) {
                for (SubtitleCue cue : V2Store.parseSrt(text)) {
                    cue.startMs += offsetMs;
                    cue.endMs += offsetMs;
                    cues.add(cue);
                }
            }
            if (cues.isEmpty() && !text.isEmpty()) {
                throw new IllegalStateException("Cloud ASR คืนข้อความแล้ว แต่ไม่มี timestamp/segments สำหรับสร้าง SRT (response_format ต้องรองรับ SRT หรือ verbose_json)");
            }
        }
        return cues;
    }

    private static void writeFormField(DataOutputStream dos, String boundary, String name, String val) throws Exception {
        dos.writeBytes("--" + boundary + "\r\n");
        dos.writeBytes("Content-Disposition: form-data; name=\"" + name + "\"\r\n\r\n");
        dos.write(val.getBytes(StandardCharsets.UTF_8));
        dos.writeBytes("\r\n");
    }

    private static String readStream(InputStream is) throws Exception {
        if (is == null) return "";
        ByteArrayOutputStream bos = new ByteArrayOutputStream();
        try (BufferedInputStream bis = new BufferedInputStream(is)) {
            byte[] buf = new byte[8192]; int n;
            while ((n = bis.read(buf)) > 0) bos.write(buf, 0, n);
        }
        return new String(bos.toByteArray(), StandardCharsets.UTF_8);
    }
}
