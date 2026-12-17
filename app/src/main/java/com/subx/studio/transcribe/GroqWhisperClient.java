package com.subx.studio.transcribe;

import android.content.Context;
import android.net.Uri;

import com.subx.studio.core.BatchTranslator;
import com.subx.studio.core.PrefsManager;
import com.subx.studio.model.SubtitleCue;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.DataOutputStream;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicBoolean;

public final class GroqWhisperClient {
    public interface Progress { void onChunk(int chunkIndex, int cuesSoFar); }
    private static final int SAMPLE_RATE = 16000;
    private static final int CHUNK_SAMPLES = SAMPLE_RATE * 300; // 5 mins (~9.6MB WAV < 25MB limit)

    public static List<SubtitleCue> transcribe(Context ctx, Uri mediaUri, String lang,
                                               PrefsManager prefs, AtomicBoolean cancelled,
                                               Progress cb) throws Exception {
        List<String> keys = BatchTranslator.parseKeys(prefs.getProviderApiKeys("groq"));
        if (keys.isEmpty()) keys = BatchTranslator.parseKeys(prefs.getProviderApiKeys(prefs.getActiveProvider()));
        if (keys.isEmpty()) throw new RuntimeException("ยังไม่ได้ใส่ Groq API Key ในหน้า Settings");

        final List<SubtitleCue> allCues = new ArrayList<>();
        final ByteArrayOutputStream pcmBuf = new ByteArrayOutputStream();
        final long[] chunkStartSample = {0};
        final int[] chunkIdx = {0};
        final int[] seq = {0};
        final int[] keyIdx = {0};
        final List<String> finalKeys = keys;

        AudioDecoder.decodeStream(ctx, mediaUri, 60, (pcm, startSample) -> {
            if (cancelled.get()) throw new InterruptedException("ยกเลิกแล้ว");
            for (float f : pcm) {
                int s = Math.max(-32768, Math.min(32767, Math.round(f * 32767f)));
                pcmBuf.write(s & 0xFF);
                pcmBuf.write((s >> 8) & 0xFF);
            }
            if (pcmBuf.size() >= CHUNK_SAMPLES * 2) {
                flushChunk(pcmBuf.toByteArray(), chunkStartSample[0], lang, finalKeys, keyIdx, allCues, seq);
                chunkStartSample[0] += pcmBuf.size() / 2;
                pcmBuf.reset();
                chunkIdx[0]++;
                if (cb != null) cb.onChunk(chunkIdx[0], allCues.size());
            }
        });
        if (!cancelled.get() && pcmBuf.size() > SAMPLE_RATE) {
            flushChunk(pcmBuf.toByteArray(), chunkStartSample[0], lang, finalKeys, keyIdx, allCues, seq);
            chunkIdx[0]++;
            if (cb != null) cb.onChunk(chunkIdx[0], allCues.size());
        }
        return allCues;
    }

    private static void flushChunk(byte[] pcmBytes, long startSample, String lang,
                                   List<String> keys, int[] keyIdx,
                                   List<SubtitleCue> out, int[] seq) throws Exception {
        byte[] wav = wrapWav(pcmBytes, SAMPLE_RATE);
        String srt = null;
        Exception lastErr = null;
        for (int a = 0; a < Math.max(keys.size(), 2); a++) {
            String key = keys.get((keyIdx[0] + a) % keys.size());
            try {
                srt = uploadGroq(wav, lang, key);
                keyIdx[0] = (keyIdx[0] + a) % keys.size();
                break;
            } catch (Exception e) {
                lastErr = e;
                Thread.sleep(800);
            }
        }
        if (srt == null) throw lastErr != null ? lastErr : new RuntimeException("Groq Whisper ผิดพลาด");
        long offsetMs = (startSample * 1000L) / SAMPLE_RATE;
        List<SrtFile.Cue> parsed = SrtFile.parse(new ByteArrayInputStream(srt.getBytes(StandardCharsets.UTF_8)));
        for (SrtFile.Cue c : parsed) {
            if (c.text != null && !c.text.trim().isEmpty()) {
                out.add(new SubtitleCue(++seq[0], c.startMs + offsetMs, c.endMs + offsetMs, c.text.trim(), ""));
            }
        }
    }

    private static String uploadGroq(byte[] wav, String lang, String apiKey) throws Exception {
        String boundary = "----SubXBoundary" + System.currentTimeMillis();
        HttpURLConnection conn = (HttpURLConnection) new URL("https://api.groq.com/openai/v1/audio/transcriptions").openConnection();
        conn.setRequestMethod("POST");
        conn.setConnectTimeout(25000);
        conn.setReadTimeout(120000);
        conn.setDoOutput(true);
        conn.setRequestProperty("Authorization", "Bearer " + apiKey);
        conn.setRequestProperty("Content-Type", "multipart/form-data; boundary=" + boundary);

        try (DataOutputStream dos = new DataOutputStream(conn.getOutputStream())) {
            writeField(dos, boundary, "model", "whisper-large-v3-turbo");
            writeField(dos, boundary, "response_format", "srt");
            if (lang != null && !lang.isEmpty() && !"auto".equals(lang)) {
                writeField(dos, boundary, "language", lang);
            }
            dos.writeBytes("--" + boundary + "\r\n");
            dos.writeBytes("Content-Disposition: form-data; name=\"file\"; filename=\"chunk.wav\"\r\n");
            dos.writeBytes("Content-Type: audio/wav\r\n\r\n");
            dos.write(wav);
            dos.writeBytes("\r\n--" + boundary + "--\r\n");
        }
        int code = conn.getResponseCode();
        InputStream is = (code >= 200 && code < 300) ? conn.getInputStream() : conn.getErrorStream();
        ByteArrayOutputStream baos = new ByteArrayOutputStream();
        if (is != null) {
            byte[] buf = new byte[8192]; int n;
            while ((n = is.read(buf)) > 0) baos.write(buf, 0, n);
            is.close();
        }
        String resp = baos.toString("UTF-8");
        if (code < 200 || code >= 300) throw new RuntimeException("Groq HTTP " + code + ": " + resp);
        return resp;
    }

    private static void writeField(DataOutputStream dos, String b, String name, String val) throws Exception {
        dos.writeBytes("--" + b + "\r\nContent-Disposition: form-data; name=\"" + name + "\"\r\n\r\n" + val + "\r\n");
    }

    private static byte[] wrapWav(byte[] pcm, int sr) {
        int dataLen = pcm.length, totalLen = dataLen + 36, byteRate = sr * 2;
        byte[] h = new byte[44 + dataLen];
        h[0]='R';h[1]='I';h[2]='F';h[3]='F';
        putInt(h, 4, totalLen);
        h[8]='W';h[9]='A';h[10]='V';h[11]='E';h[12]='f';h[13]='m';h[14]='t';h[15]=' ';
        putInt(h, 16, 16); putShort(h, 20, 1); putShort(h, 22, 1);
        putInt(h, 24, sr); putInt(h, 28, byteRate); putShort(h, 32, 2); putShort(h, 34, 16);
        h[36]='d';h[37]='a';h[38]='t';h[39]='a'; putInt(h, 40, dataLen);
        System.arraycopy(pcm, 0, h, 44, dataLen);
        return h;
    }
    private static void putInt(byte[] b, int o, int v) { b[o]=(byte)v; b[o+1]=(byte)(v>>8); b[o+2]=(byte)(v>>16); b[o+3]=(byte)(v>>24); }
    private static void putShort(byte[] b, int o, int v) { b[o]=(byte)v; b[o+1]=(byte)(v>>8); }
}
