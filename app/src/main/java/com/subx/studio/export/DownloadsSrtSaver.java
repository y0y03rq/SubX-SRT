package com.subx.studio.export;

import android.content.ContentResolver;
import android.content.ContentValues;
import android.content.Context;
import android.net.Uri;
import android.os.Build;
import android.os.Environment;
import android.provider.MediaStore;

import java.io.File;
import java.io.FileOutputStream;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;

public class DownloadsSrtSaver {

    public static String buildCleanSrtName(String rawDisplayName) {
        String base = (rawDisplayName == null || rawDisplayName.trim().isEmpty())
            ? "subx_output" : rawDisplayName.trim();
        int dot = base.lastIndexOf('.');
        if (dot > 0) base = base.substring(0, dot);
        base = base.replaceAll("[\\\\/:*?\"<>|]", "_").trim();
        if (base.isEmpty()) base = "subx_output";
        return base + ".srt";
    }

    public static String saveSrtToDownloads(Context context, String rawDisplayName, String srtContent) throws Exception {
        String fileName = buildCleanSrtName(rawDisplayName);
        byte[] data = (srtContent != null ? srtContent : "").getBytes(StandardCharsets.UTF_8);

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            ContentResolver cr = context.getContentResolver();
            ContentValues cv = new ContentValues();
            cv.put(MediaStore.Downloads.DISPLAY_NAME, fileName);
            cv.put(MediaStore.Downloads.MIME_TYPE, "application/x-subrip");
            cv.put(MediaStore.Downloads.RELATIVE_PATH, Environment.DIRECTORY_DOWNLOADS + "/SubX_SRT");
            cv.put(MediaStore.Downloads.IS_PENDING, 1);

            Uri uri = cr.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, cv);
            if (uri == null) throw new IllegalStateException("ไม่สามารถสร้างไฟล์ใน Downloads ได้");

            try (OutputStream os = cr.openOutputStream(uri)) {
                if (os == null) throw new IllegalStateException("ไม่สามารถเปิดสตรีมเขียนไฟล์ใน Downloads ได้");
                os.write(data);
                os.flush();
            } finally {
                cv.clear();
                cv.put(MediaStore.Downloads.IS_PENDING, 0);
                cr.update(uri, cv, null, null);
            }
            return "Downloads/SubX_SRT/" + fileName;
        } else {
            File dir = new File(Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS), "SubX_SRT");
            if (!dir.exists()) dir.mkdirs();
            File out = new File(dir, fileName);
            try (FileOutputStream fos = new FileOutputStream(out)) {
                fos.write(data);
                fos.flush();
            }
            return out.getAbsolutePath();
        }
    }
}
