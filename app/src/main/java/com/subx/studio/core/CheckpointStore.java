package com.subx.studio.core;

import android.content.Context;
import com.subx.studio.model.SubtitleCue;
import org.json.JSONArray;
import org.json.JSONObject;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.List;

public class CheckpointStore {
    private final File checkpointDir;

    public CheckpointStore(Context context) {
        this.checkpointDir = new File(context.getFilesDir(), "checkpoints");
        if (!checkpointDir.exists()) checkpointDir.mkdirs();
    }

    public static String computeFingerprint(String uriString, long fileSize, int audioTrack, String modelVersion) {
        try {
            MessageDigest md = MessageDigest.getInstance("SHA-256");
            byte[] hash = md.digest((uriString + "|" + fileSize + "|" + audioTrack + "|" + modelVersion).getBytes(StandardCharsets.UTF_8));
            StringBuilder sb = new StringBuilder();
            for (int i = 0; i < 16 && i < hash.length; i++) sb.append(String.format("%02x", hash[i]));
            return sb.toString();
        } catch (Exception e) {
            return String.valueOf((uriString + fileSize + audioTrack + modelVersion).hashCode());
        }
    }

    public void saveAsrCheckpoint(String fingerprint, long lastProcessedMs, List<SubtitleCue> cues) {
        try {
            JSONObject root = new JSONObject();
            root.put("fingerprint", fingerprint);
            root.put("lastProcessedMs", lastProcessedMs);
            JSONArray arr = new JSONArray();
            for (SubtitleCue cue : cues) arr.put(cue.toJson());
            root.put("cues", arr);
            try (FileOutputStream fos = new FileOutputStream(new File(checkpointDir, fingerprint + "_asr.json"))) {
                fos.write(root.toString().getBytes(StandardCharsets.UTF_8));
            }
        } catch (Exception ignored) {}
    }

    public CheckpointData loadAsrCheckpoint(String fingerprint) {
        File file = new File(checkpointDir, fingerprint + "_asr.json");
        if (!file.exists()) return null;
        try (FileInputStream fis = new FileInputStream(file)) {
            byte[] data = new byte[(int) file.length()];
            int read = fis.read(data);
            JSONObject root = new JSONObject(new String(data, 0, Math.max(0, read), StandardCharsets.UTF_8));
            JSONArray arr = root.optJSONArray("cues");
            List<SubtitleCue> cues = new ArrayList<>();
            if (arr != null) {
                for (int i = 0; i < arr.length(); i++) cues.add(SubtitleCue.fromJson(arr.getJSONObject(i)));
            }
            return new CheckpointData(root.optLong("lastProcessedMs", 0L), cues);
        } catch (Exception e) {
            return null;
        }
    }

    
    public static int loadInto(Context ctx, String key, List<SubtitleCue> target) {
        CheckpointData d = new CheckpointStore(ctx).loadAsrCheckpoint(key);
        if (d == null || d.cues == null) return 0;
        int n = Math.min(d.cues.size(), target.size());
        for (int i = 0; i < n; i++) target.get(i).translatedText = d.cues.get(i).translatedText;
        return n;
    }

    public static void save(Context ctx, String key, List<SubtitleCue> cues) {
        new CheckpointStore(ctx).saveAsrCheckpoint(key, 0L, cues);
    }

    public static void clear(Context ctx, String key) {
        File f = new File(new File(ctx.getFilesDir(), "checkpoints"), key + "_asr.json");
        if (f.exists()) f.delete();
    }

    public static class CheckpointData {
        public final long lastProcessedMs;
        public final List<SubtitleCue> cues;
        public CheckpointData(long lastProcessedMs, List<SubtitleCue> cues) {
            this.lastProcessedMs = lastProcessedMs;
            this.cues = cues;
        }
    }
}
