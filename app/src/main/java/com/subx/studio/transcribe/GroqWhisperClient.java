package com.subx.studio.transcribe;

import android.content.Context;
import android.net.Uri;
import com.subx.studio.core.BatchTranslator;
import com.subx.studio.core.PrefsManager;
import com.subx.studio.model.SubtitleCue;
import java.io.*;
import java.net.*;
import java.nio.charset.StandardCharsets;
import java.util.*;
import java.util.concurrent.atomic.AtomicBoolean;

public final class GroqWhisperClient {
    public interface Progress { void onChunk(int chunkIndex, int cuesSoFar); }
    private static final int SAMPLE_RATE = 16000;
    private static final int CHUNK_SAMPLES = SAMPLE_RATE * 300;

    public static List<SubtitleCue> transcribe(Context ctx, Uri mediaUri, String lang,
                                               PrefsManager prefs, AtomicBoolean cancelled, Progress cb) throws Exception {
        List<String> keys = BatchTranslator.parseKeys(prefs.getProviderApiKeys(PrefsManager.PROVIDER_GROQ));
        if (keys.isEmpty()) keys = BatchTranslator.parseKeys(prefs.getProviderApiKeys(prefs.getActiveProvider()));
        if (keys.isEmpty()) throw new RuntimeException("ยังไม่ได้ใส่ Groq API Key ในหน้า Settings");
        return runAsr(ctx, mediaUri, "https://api.groq.com/openai/v1/audio/transcriptions",
                "whisper-large-v3-turbo", lang, keys, cancelled, cb);
    }

    public static List<SubtitleCue> transcribeCustom(Context ctx, Uri mediaUri, String lang,
                                                     PrefsManager prefs, AtomicBoolean cancelled, Progress cb) throws Exception {
        String url = prefs.getCustomAsrUrl().trim();
        if (url.isEmpty()) throw new RuntimeException("กรุณาใส่ Custom ASR URL ในหน้า Settings");
        while (url.endsWith("/")) url = url.substring(0, url.length() - 1);
        if (!url.endsWith("/audio/transcriptions") && !url.contains("/transcriptions")) url = url + "/audio/transcriptions";
        String model = prefs.getCustomAsrModel().trim();
        if (model.isEmpty()) model = "whisper-large-v3-turbo";
        List<String> keys = BatchTranslator.parseKeys(prefs.getCustomAsrKey());
        if (keys.isEmpty()) keys = BatchTranslator.parseKeys(prefs.getProviderApiKeys(prefs.getActiveProvider()));
        if (keys.isEmpty()) keys.add("");
        return runAsr(ctx, mediaUri, url, model, lang, keys, cancelled, cb);
    }

    private static List<SubtitleCue> runAsr(Context ctx, Uri mediaUri, String endpoint, String model, String lang,
                                            List<String> keys, AtomicBoolean cancelled, Progress cb) throws Exception {
        final List<SubtitleCue> allCues = new ArrayList<>();
        final ByteArrayOutputStream pcmBuf = new ByteArrayOutputStream();
        final long[] chunkStart = {0};
        final int[] chunkIdx = {0}, seq = {0}, keyIdx = {0};
        AudioDecoder.decodeStream(ctx, mediaUri, 60, (pcm, startSample) -> {
            if (cancelled.get()) throw new InterruptedException("ยกเลิกแล้ว");
            for (float f : pcm) {
                int s = Math.max(-32768, Math.min(32767, Math.round(f * 32767f)));
                pcmBuf.write(s & 0xFF); pcmBuf.write((s >> 8) & 0xFF);
            }
            if (pcmBuf.size() >= CHUNK_SAMPLES * 2) {
                flushChunk(endpoint, model, pcmBuf.toByteArray(), chunkStart[0], lang, keys, keyIdx, allCues, seq);
                chunkStart[0] += pcmBuf.size() / 2; pcmBuf.reset(); chunkIdx[0]++;
                if (cb != null) cb.onChunk(chunkIdx[0], allCues.size());
            }
        });
        if (!cancelled.get() && pcmBuf.size() > SAMPLE_RATE) {
            flushChunk(endpoint, model, pcmBuf.toByteArray(), chunkStart[0], lang, keys, keyIdx, allCues, seq);
            chunkIdx[0]++; if (cb != null) cb.onChunk(chunkIdx[0], allCues.size());
        }
        return allCues;
    }

    private static void flushChunk(String endpoint, String model, byte[] pcmBytes, long startSample, String lang,
                                   List<String> keys, int[] keyIdx, List<SubtitleCue> out, int[] seq) throws Exception {
        byte[] wav = wrapWav(pcmBytes, SAMPLE_RATE);
        String srt = null; Exception lastErr = null;
        for (int a = 0; a < Math.max(keys.size(), 2); a++) {
            String key = keys.get((keyIdx[0] + a) % keys.size());
            try { srt = uploadAsr(endpoint, model, wav, lang, key); keyIdx[0] = (keyIdx[0] + a) % keys.size(); break; }
            catch (Exception e) { lastErr = e; Thread.sleep(800); }
        }
        if (srt == null) throw lastErr != null ? lastErr : new RuntimeException("ASR API ผิดพลาด");
        long offsetMs = (startSample * 1000L) / SAMPLE_RATE;
        for (SrtFile.Cue c : SrtFile.parse(new ByteArrayInputStream(srt.getBytes(StandardCharsets.UTF_8)))) {
            if (c.text != null && !c.text.trim().isEmpty())
                out.add(new SubtitleCue(++seq[0], c.startMs + offsetMs, c.endMs + offsetMs, c.text.trim(), ""));
        }
    }

    private static String uploadAsr(String endpoint, String model, byte[] wav, String lang, String apiKey) throws Exception {
        String b = "----SubXBoundary" + System.currentTimeMillis();
        HttpURLConnection conn = (HttpURLConnection) new URL(endpoint).openConnection();
        conn.setRequestMethod("POST"); conn.setConnectTimeout(25000); conn.setReadTimeout(120000); conn.setDoOutput(true);
        if (apiKey != null && !apiKey.trim().isEmpty()) conn.setRequestProperty("Authorization", "Bearer " + apiKey.trim());
        conn.setRequestProperty("Content-Type", "multipart/form-data; boundary=" + b);
        try (DataOutputStream dos = new DataOutputStream(conn.getOutputStream())) {
            writeField(dos, b, "model", model); writeField(dos, b, "response_format", "srt");
            if (lang != null && !lang.isEmpty() && !"auto".equals(lang)) writeField(dos, b, "language", lang);
            dos.writeBytes("--" + b + "\r\nContent-Disposition: form-data; name=\"file\"; filename=\"chunk.wav\"\r\nContent-Type: audio/wav\r\n\r\n");
            dos.write(wav); dos.writeBytes("\r\n--" + b + "--\r\n");
        }
        int code = conn.getResponseCode();
        InputStream is = (code >= 200 && code < 300) ? conn.getInputStream() : conn.getErrorStream();
        ByteArrayOutputStream baos = new ByteArrayOutputStream();
        if (is != null) { byte[] buf = new byte[8192]; int n; while ((n = is.read(buf)) > 0) baos.write(buf, 0, n); is.close(); }
        String resp = baos.toString("UTF-8");
        if (code < 200 || code >= 300) throw new RuntimeException("ASR HTTP " + code + ": " + resp);
        return resp;
    }

    private static void writeField(DataOutputStream dos, String b, String n, String v) throws Exception {
        dos.writeBytes("--" + b + "\r\nContent-Disposition: form-data; name=\"" + n + "\"\r\n\r\n" + v + "\r\n");
    }

    private static byte[] wrapWav(byte[] pcm, int sr) {
        int d = pcm.length; byte[] h = new byte[44 + d];
        h[0]='R';h[1]='I';h[2]='F';h[3]='F'; putInt(h, 4, d + 36);
        h[8]='W';h[9]='A';h[10]='V';h[11]='E';h[12]='f';h[13]='m';h[14]='t';h[15]=' ';
        putInt(h, 16, 16); putShort(h, 20, 1); putShort(h, 22, 1);
        putInt(h, 24, sr); putInt(h, 28, sr * 2); putShort(h, 32, 2); putShort(h, 34, 16);
        h[36]='d';h[37]='a';h[38]='t';h[39]='a'; putInt(h, 40, d);
        System.arraycopy(pcm, 0, h, 44, d); return h;
    }
    private static void putInt(byte[] b, int o, int v) { b[o]=(byte)v; b[o+1]=(byte)(v>>8); b[o+2]=(byte)(v>>16); b[o+3]=(byte)(v>>24); }
    private static void putShort(byte[] b, int o, int v) { b[o]=(byte)v; b[o+1]=(byte)(v>>8); }
}
