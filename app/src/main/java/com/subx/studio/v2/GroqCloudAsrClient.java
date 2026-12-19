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

/**
 * ถอดเสียงความเร็วสูงด้วย Groq Whisper Turbo:
 * ใช้ MediaExtractor + MediaMuxer ดึงเฉพาะแทร็กเสียง (.m4a) ใน < 1 วินาที ไม่ต้องแปลง MP3
 */
public class GroqCloudAsrClient {

    public static List<SubtitleCue> transcribe(Context ctx, Uri mediaUri, String apiKeysCsv, String lang) throws Exception {
        String[] keys = apiKeysCsv.split(",");
        File audioFile = extractAudioFast(ctx, mediaUri);
        try {
            if (audioFile.length() > 24L * 1024L * 1024L) {
                throw new IllegalStateException("ไฟล์เสียงใหญ่กว่า 24MB (สลับไปใช้ SenseVoice Offline อัตโนมัติ)");
            }
            Exception lastErr = null;
            for (String rawKey : keys) {
                String key = rawKey.trim();
                if (key.isEmpty()) continue;
                try {
                    return callGroqWhisper(audioFile, key, lang);
                } catch (Exception e) {
                    lastErr = e;
                }
            }
            throw (lastErr != null ? lastErr : new IllegalStateException("ไม่มี Groq API Key ที่ใช้งานได้"));
        } finally {
            if (audioFile.exists()) audioFile.delete();
        }
    }

    private static File extractAudioFast(Context ctx, Uri uri) throws Exception {
        File out = new File(ctx.getCacheDir(), "subx_audio_" + System.currentTimeMillis() + ".m4a");
        MediaExtractor ex = new MediaExtractor();
        MediaMuxer mux = null;
        try {
            ex.setDataSource(ctx, uri, null);
            int aTrack = -1;
            String mime = "";
            for (int i = 0; i < ex.getTrackCount(); i++) {
                String m = ex.getTrackFormat(i).getString(MediaFormat.KEY_MIME);
                if (m != null && m.startsWith("audio/")) { aTrack = i; mime = m; break; }
            }
            if (aTrack < 0) throw new IllegalStateException("ไม่พบแทร็กเสียงในไฟล์");

            // ถ้าเป็นไฟล์เสียง MP3/OGG/WAV อยู่แล้ว คัดลอกตรงได้เลย
            if (mime.contains("mpeg") || mime.contains("mp3") || mime.contains("wav")) {
                File rawOut = new File(ctx.getCacheDir(), "subx_audio_" + System.currentTimeMillis() + ".mp3");
                try (InputStream is = ctx.getContentResolver().openInputStream(uri);
                     FileOutputStream fos = new FileOutputStream(rawOut)) {
                    byte[] buf = new byte[65536]; int n;
                    while ((n = is.read(buf)) > 0) fos.write(buf, 0, n);
                }
                return rawOut;
            }

            ex.selectTrack(aTrack);
            MediaFormat fmt = ex.getTrackFormat(aTrack);
            mux = new MediaMuxer(out.getAbsolutePath(), MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4);
            int muxTrack = mux.addTrack(fmt);
            mux.start();
            ByteBuffer buf = ByteBuffer.allocate(256 * 1024);
            MediaCodec.BufferInfo info = new MediaCodec.BufferInfo();
            while (true) {
                int sz = ex.readSampleData(buf, 0);
                if (sz < 0) break;
                info.offset = 0; info.size = sz;
                info.presentationTimeUs = ex.getSampleTime();
                info.flags = ex.getSampleFlags();
                mux.writeSampleData(muxTrack, buf, info);
                ex.advance();
            }
            return out;
        } finally {
            try { if (mux != null) { mux.stop(); mux.release(); } } catch (Exception ignored) {}
            try { ex.release(); } catch (Exception ignored) {}
        }
    }

    private static List<SubtitleCue> callGroqWhisper(File audioFile, String apiKey, String lang) throws Exception {
        String boundary = "----SubXBoundary" + System.currentTimeMillis();
        HttpURLConnection conn = (HttpURLConnection) new URL("https://api.groq.com/openai/v1/audio/transcriptions").openConnection();
        conn.setRequestMethod("POST");
        conn.setDoOutput(true);
        conn.setConnectTimeout(30_000);
        conn.setReadTimeout(90_000);
        conn.setRequestProperty("Authorization", "Bearer " + apiKey);
        conn.setRequestProperty("Content-Type", "multipart/form-data; boundary=" + boundary);

        try (DataOutputStream dos = new DataOutputStream(conn.getOutputStream())) {
            writeFormField(dos, boundary, "model", "whisper-large-v3-turbo");
            writeFormField(dos, boundary, "response_format", "verbose_json");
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
        if (code < 200 || code >= 300) {
            throw new IllegalStateException("Groq ASR HTTP " + code + ": " + body);
        }

        JSONObject obj = new JSONObject(body);
        JSONArray segs = obj.optJSONArray("segments");
        List<SubtitleCue> cues = new ArrayList<>();
        if (segs != null) {
            int idx = 1;
            for (int i = 0; i < segs.length(); i++) {
                JSONObject s = segs.getJSONObject(i);
                long st = (long) (s.optDouble("start", 0) * 1000.0);
                long en = (long) (s.optDouble("end", st / 1000.0 + 2.0) * 1000.0);
                String txt = s.optString("text", "").trim();
                if (!txt.isEmpty()) cues.add(new SubtitleCue(idx++, st, en, txt, ""));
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
