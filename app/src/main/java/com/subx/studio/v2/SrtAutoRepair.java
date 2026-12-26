package com.subx.studio.v2;

import android.content.Context;
import com.subx.studio.model.SubtitleCue;
import org.json.JSONArray;
import java.io.*;
import java.nio.charset.StandardCharsets;
import java.util.*;

public class SrtAutoRepair {

    public static void repairCues(List<SubtitleCue> cues) {
        if (cues == null || cues.isEmpty()) return;
        cues.sort((a, b) -> Long.compare(a.startMs, b.startMs));
        for (int i = 0; i < cues.size(); i++) {
            SubtitleCue c = cues.get(i);
            if (c.startMs < 0) c.startMs = 0;
            if (c.endMs <= c.startMs) c.endMs = c.startMs + 1500L;
            if (i + 1 < cues.size() && c.endMs > cues.get(i + 1).startMs) {
                c.endMs = Math.max(c.startMs + 300L, cues.get(i + 1).startMs - 50L);
            }
            c.cueId = i + 1;
        }
    }

    private static File ckptFile(Context ctx, String jobId) {
        String safe = (jobId == null ? "tmp" : jobId).replaceAll("[^a-zA-Z0-9_-]", "_");
        return new File(ctx.getFilesDir(), "subx_ckpt_" + safe + ".json");
    }

    public static void saveCheckpoint(Context ctx, V2Store.JobItem job) {
        if (ctx == null || job == null || job.cues == null || job.cues.isEmpty()) return;
        try {
            JSONArray arr = new JSONArray();
            for (SubtitleCue c : job.cues) arr.put(c.toJson());
            try (FileOutputStream fos = new FileOutputStream(ckptFile(ctx, job.id))) {
                fos.write(arr.toString().getBytes(StandardCharsets.UTF_8));
            }
        } catch (Exception ignored) {}
    }

    public static List<SubtitleCue> loadCheckpoint(Context ctx, V2Store.JobItem job) {
        if (ctx == null || job == null) return null;
        File f = ckptFile(ctx, job.id);
        if (!f.exists()) return null;
        try {
            StringBuilder sb = new StringBuilder();
            try (BufferedReader br = new BufferedReader(new InputStreamReader(new FileInputStream(f), StandardCharsets.UTF_8))) {
                String line; while ((line = br.readLine()) != null) sb.append(line);
            }
            JSONArray arr = new JSONArray(sb.toString());
            List<SubtitleCue> list = new ArrayList<>();
            for (int i = 0; i < arr.length(); i++) list.add(SubtitleCue.fromJson(arr.getJSONObject(i)));
            return list.isEmpty() ? null : list;
        } catch (Exception e) {
            return null;
        }
    }

    public static void clearCheckpoint(Context ctx, V2Store.JobItem job) {
        try {
            File f = ckptFile(ctx, job.id);
            if (f.exists()) f.delete();
        } catch (Exception ignored) {}
    }
}
