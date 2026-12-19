package com.subx.studio.v2;

import android.content.Context;

import java.io.BufferedInputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;

/**
 * ตัวดาวน์โหลดโมเดล SenseVoice INT8 โดยตรงจาก HuggingFace
 * รองรับ HTTP 301/302/307/308 Cross-Host Redirect และเขียนไฟล์แบบ Atomic (.tmp -> final)
 */
public class V2ModelDownloader {

    private static final String BASE_URL =
        "https://huggingface.co/csukuangfj/sherpa-onnx-sense-voice-zh-en-ja-ko-yue-2024-07-17/resolve/main/";

    public interface Callback {
        void onProgress(int percent, String statusText);
    }

    public static void downloadSenseVoiceInt8(Context ctx, Callback cb) throws Exception {
        File dir = new File(ctx.getFilesDir(), "models");
        if (!dir.exists() && !dir.mkdirs()) {
            throw new IllegalStateException("สร้างโฟลเดอร์เก็บโมเดลไม่สำเร็จ: " + dir.getAbsolutePath());
        }

        File tokensFile = new File(dir, "tokens.txt");
        if (!tokensFile.exists() || tokensFile.length() < 10_000) {
            if (cb != null) cb.onProgress(2, "กำลังดาวน์โหลด tokens.txt...");
            downloadFileWithRedirects(BASE_URL + "tokens.txt", tokensFile, (pct, mb, totMb) -> {
                if (cb != null) cb.onProgress(Math.min(5, pct / 20), "กำลังดาวน์โหลด tokens.txt...");
            });
        }

        File modelFile = new File(dir, "model.int8.onnx");
        if (!modelFile.exists() || modelFile.length() < 100_000_000L) {
            downloadFileWithRedirects(BASE_URL + "model.int8.onnx", modelFile, (pct, mb, totMb) -> {
                if (cb != null) {
                    int uiPct = 5 + (int) (pct * 0.95f);
                    String msg = totMb > 0
                        ? String.format(java.util.Locale.US, "กำลังโหลด model.int8.onnx: %.1f / %.1f MB (%d%%)", mb, totMb, uiPct)
                        : String.format(java.util.Locale.US, "กำลังโหลด model.int8.onnx: %.1f MB", mb);
                    cb.onProgress(Math.min(99, uiPct), msg);
                }
            });
        }

        if (cb != null) cb.onProgress(100, "✅ ดาวน์โหลด SenseVoice INT8 เสร็จสมบูรณ์!");
    }

    private interface FileProgress {
        void onUpdate(int pct, double mb, double totMb);
    }

    private static void downloadFileWithRedirects(String startUrl, File dest, FileProgress fp) throws Exception {
        String urlStr = startUrl;
        HttpURLConnection conn = null;
        for (int hops = 0; hops < 8; hops++) {
            conn = (HttpURLConnection) new URL(urlStr).openConnection();
            conn.setInstanceFollowRedirects(false);
            conn.setConnectTimeout(30_000);
            conn.setReadTimeout(60_000);
            conn.setRequestProperty("User-Agent", "Mozilla/5.0 SubXStudio/2.2");
            int code = conn.getResponseCode();
            if (code == 301 || code == 302 || code == 303 || code == 307 || code == 308) {
                String loc = conn.getHeaderField("Location");
                conn.disconnect();
                if (loc == null || loc.isEmpty()) throw new IllegalStateException("Redirect Location ว่างเปล่า");
                urlStr = new URL(new URL(urlStr), loc).toString();
                continue;
            }
            if (code < 200 || code >= 300) {
                conn.disconnect();
                throw new IllegalStateException("ดาวน์โหลดไม่สำเร็จ HTTP " + code);
            }
            break;
        }
        if (conn == null) throw new IllegalStateException("เชื่อมต่อเซิร์ฟเวอร์ดาวน์โหลดไม่ได้");

        long totalBytes = conn.getContentLengthLong();
        File tmp = new File(dest.getParentFile(), dest.getName() + ".tmp");
        try (InputStream is = new BufferedInputStream(conn.getInputStream(), 65536);
             FileOutputStream fos = new FileOutputStream(tmp)) {
            byte[] buf = new byte[65536];
            long downloaded = 0;
            int n;
            long lastNotify = 0;
            while ((n = is.read(buf)) != -1) {
                fos.write(buf, 0, n);
                downloaded += n;
                long now = System.currentTimeMillis();
                if (fp != null && (now - lastNotify >= 250 || downloaded == totalBytes)) {
                    lastNotify = now;
                    int pct = totalBytes > 0 ? (int) ((downloaded * 100L) / totalBytes) : 0;
                    fp.onUpdate(pct, downloaded / (1024.0 * 1024.0), totalBytes > 0 ? totalBytes / (1024.0 * 1024.0) : -1);
                }
            }
            fos.flush();
        } catch (Exception e) {
            if (tmp.exists()) tmp.delete();
            throw e;
        } finally {
            conn.disconnect();
        }

        if (dest.exists()) dest.delete();
        if (!tmp.renameTo(dest)) {
            throw new IllegalStateException("บันทึกไฟล์โมเดลไม่สำเร็จ: " + dest.getName());
        }
    }
}
