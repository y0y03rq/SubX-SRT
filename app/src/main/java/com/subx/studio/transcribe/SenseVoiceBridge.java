package com.subx.studio.transcribe;

import android.content.Context;

import com.k2fsa.sherpa.onnx.FeatureConfig;
import com.k2fsa.sherpa.onnx.OfflineModelConfig;
import com.k2fsa.sherpa.onnx.OfflineRecognizer;
import com.k2fsa.sherpa.onnx.OfflineRecognizerConfig;
import com.k2fsa.sherpa.onnx.OfflineSenseVoiceModelConfig;
import com.k2fsa.sherpa.onnx.OfflineStream;
import com.subx.studio.model.SubtitleCue;

import java.io.File;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;

public class SenseVoiceBridge {
    public static final String URL_MODEL_INT8 =
        "https://huggingface.co/csukuangfj/sherpa-onnx-sense-voice-zh-en-ja-ko-yue-2024-07-17/resolve/main/model.int8.onnx";
    public static final String URL_TOKENS =
        "https://huggingface.co/csukuangfj/sherpa-onnx-sense-voice-zh-en-ja-ko-yue-2024-07-17/resolve/main/tokens.txt";

    private static volatile OfflineRecognizer cachedRecognizer;
    private static volatile String cachedKey = "";

    public interface DownloadProgress {
        void onProgress(String statusText, int percent);
    }

    public static File getModelsDir(Context context) {
        File dir = new File(context.getFilesDir(), "models");
        if (!dir.exists()) dir.mkdirs();
        return dir;
    }

    public static File findModelFile(Context context, String fileName) {
        File[] candidates = new File[] {
            new File(context.getFilesDir(), "models/" + fileName),
            new File(context.getFilesDir(), "sensevoice/" + fileName),
            new File(context.getFilesDir(), fileName),
            new File(context.getExternalFilesDir(null), "models/" + fileName)
        };
        for (File f : candidates) {
            if (f != null && f.exists() && f.length() > 0) return f;
        }
        return new File(getModelsDir(context), fileName);
    }

    public static boolean isModelReady(Context context) {
        File model = findModelFile(context, "model.int8.onnx");
        File tokens = findModelFile(context, "tokens.txt");
        return model.exists() && model.length() > 100L * 1024 * 1024 && tokens.exists() && tokens.length() > 1024;
    }

    public static void downloadModels(Context context, DownloadProgress listener) throws Exception {
        File dir = getModelsDir(context);
        if (listener != null) listener.onProgress("กำลังโหลด tokens.txt...", 2);
        downloadFileAtomic(URL_TOKENS, new File(dir, "tokens.txt"), null);
        downloadFileAtomic(URL_MODEL_INT8, new File(dir, "model.int8.onnx"), (st, pct) -> {
            if (listener != null) listener.onProgress("กำลังโหลด model.int8.onnx (" + pct + "%)", Math.max(5, pct));
        });
        if (listener != null) listener.onProgress("ดาวน์โหลดโมเดล SenseVoice สำเร็จ!", 100);
    }

    private static void downloadFileAtomic(String urlStr, File dest, DownloadProgress listener) throws Exception {
        File tmp = new File(dest.getParentFile(), dest.getName() + ".tmp");
        HttpURLConnection conn = (HttpURLConnection) new URL(urlStr).openConnection();
        conn.setInstanceFollowRedirects(true);
        conn.setConnectTimeout(30_000);
        conn.setReadTimeout(60_000);
        long readSum = 0;
        long total = 0;
        try {
        int code = conn.getResponseCode();
        if (code < 200 || code >= 300) throw new IllegalStateException("Download HTTP " + code);
        total = conn.getContentLengthLong();
        try (InputStream is = conn.getInputStream(); FileOutputStream fos = new FileOutputStream(tmp)) {
            byte[] buf = new byte[16384];
            int n, lastPct = -1;
            while ((n = is.read(buf)) > 0) {
                fos.write(buf, 0, n);
                readSum += n;
                if (listener != null && total > 0) {
                    int pct = (int) ((readSum * 100L) / total);
                    if (pct != lastPct) {
                        lastPct = pct;
                        listener.onProgress("", pct);
                    }
                }
            }
        }
        } catch (Exception e) {
            tmp.delete();
            throw e;
        } finally {
            conn.disconnect();
        }
        if (total > 0 && readSum != total) {
            tmp.delete();
            throw new IllegalStateException("ดาวน์โหลดไม่ครบ (" + readSum + "/" + total + " ไบต์) กรุณาลองใหม่");
        }
        if (dest.exists()) dest.delete();
        if (!tmp.renameTo(dest)) throw new IllegalStateException("ไม่สามารถบันทึกไฟล์ " + dest.getName());
    }

    public static synchronized OfflineRecognizer getOrCreate(Context context, int numThreads, String language) {
        File model = findModelFile(context, "model.int8.onnx");
        File tokens = findModelFile(context, "tokens.txt");
        if (!model.exists() || !tokens.exists()) {
            throw new IllegalStateException("ยังไม่พบโมเดล SenseVoice กรุณากดดาวน์โหลดในแท็บ Settings");
        }
        int threads = Math.max(1, Math.min(8, numThreads));
        String lang = (language == null || language.isEmpty()) ? "auto" : language;
        String key = model.getAbsolutePath() + "|" + threads + "|" + lang;
        if (cachedRecognizer != null && key.equals(cachedKey)) return cachedRecognizer;
        if (cachedRecognizer != null) {
            try { cachedRecognizer.release(); } catch (Exception ignored) {}
            cachedRecognizer = null;
        }

        OfflineSenseVoiceModelConfig sv = new OfflineSenseVoiceModelConfig();
        sv.setModel(model.getAbsolutePath());
        sv.setLanguage(lang);
        sv.setUseInverseTextNormalization(true);

        OfflineModelConfig modelCfg = new OfflineModelConfig();
        modelCfg.setSenseVoice(sv);
        modelCfg.setTokens(tokens.getAbsolutePath());
        modelCfg.setNumThreads(threads);
        modelCfg.setProvider("cpu");
        modelCfg.setDebug(false);

        FeatureConfig feat = new FeatureConfig();
        feat.setSampleRate(16000);
        feat.setFeatureDim(80);

        OfflineRecognizerConfig cfg = new OfflineRecognizerConfig();
        cfg.setFeatConfig(feat);
        cfg.setModelConfig(modelCfg);
        cfg.setDecodingMethod("greedy_search");

        cachedRecognizer = new OfflineRecognizer(null, cfg);
        cachedKey = key;
        return cachedRecognizer;
    }

    public static SubtitleCue transcribeChunk(Context context, float[] pcm16kMono, long chunkStartMs,
                                              int cueId, int numThreads, String language,
                                              AsrBenchmarkMetrics metrics) {
        long t0 = System.currentTimeMillis();
        long durMs = (pcm16kMono.length * 1000L) / 16000L;
        if (!isModelReady(context)) {
            // Used to return a fake cue containing this warning text, which was then translated
            // and written into the user's .srt file. Fail loudly instead.
            throw new IllegalStateException("ยังไม่ได้ดาวน์โหลดโมเดล SenseVoice — ไปที่แท็บ Settings เพื่อกดดาวน์โหลด");
        }
        OfflineRecognizer recognizer = getOrCreate(context, numThreads, language);
        OfflineStream stream = recognizer.createStream();
        try {
            stream.acceptWaveform(pcm16kMono, 16000);
            recognizer.decode(stream);
            String text = recognizer.getResult(stream).getText();
            if (text != null) text = text.trim();
            if (metrics != null) metrics.inferenceTimeMs += (System.currentTimeMillis() - t0);
            if (text == null || text.isEmpty()) return null;
            return new SubtitleCue(cueId, chunkStartMs, chunkStartMs + durMs, text, "");
        } finally {
            try { stream.release(); } catch (Exception ignored) {}
        }
    }
}
