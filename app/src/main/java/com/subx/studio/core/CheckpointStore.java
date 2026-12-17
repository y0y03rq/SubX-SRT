package com.subx.studio.core;

import android.content.Context;
import com.subx.studio.model.SubtitleCue;
import org.json.JSONArray;
import org.json.JSONObject;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.nio.charset.StandardCharsets;
import java.util.List;

public final class CheckpointStore {
    private static File fileFor(Context ctx, String key) {
        File dir = new File(ctx.getFilesDir(), "checkpoints");
        if (!dir.exists()) dir.mkdirs();
        String safe = key.replaceAll("[^a-zA-Z0-9._-]", "_");
        return new File(dir, safe + ".json");
    }

    public static int loadInto(Context ctx, String key, List<SubtitleCue> cues) {
        File f = fileFor(ctx, key);
        if (!f.exists()) return 0;
        int restored = 0;
        try (FileInputStream fis = new FileInputStream(f)) {
            byte[] buf = new byte[(int) f.length()];
            int n = fis.read(buf);
            if (n <= 0) return 0;
            JSONArray arr = new JSONArray(new String(buf, 0, n, StandardCharsets.UTF_8));
            int lim = Math.min(arr.length(), cues.size());
            for (int i = 0; i < lim; i++) {
                JSONObject o = arr.getJSONObject(i);
                String th = o.optString("th", "");
                if (!th.isEmpty() && cues.get(i).originalText.equals(o.optString("orig", ""))) {
                    cues.get(i).translatedText = th;
                    restored++;
                }
            }
        } catch (Exception ignored) {}
        return restored;
    }

    public static void save(Context ctx, String key, List<SubtitleCue> cues) {
        try {
            JSONArray arr = new JSONArray();
            for (SubtitleCue c : cues) {
                arr.put(new JSONObject().put("orig", c.originalText).put("th", c.translatedText == null ? "" : c.translatedText));
            }
            try (FileOutputStream fos = new FileOutputStream(fileFor(ctx, key))) {
                fos.write(arr.toString().getBytes(StandardCharsets.UTF_8));
            }
        } catch (Exception ignored) {}
    }

    public static void clear(Context ctx, String key) {
        try { File f = fileFor(ctx, key); if (f.exists()) f.delete(); } catch (Exception ignored) {}
    }
}
