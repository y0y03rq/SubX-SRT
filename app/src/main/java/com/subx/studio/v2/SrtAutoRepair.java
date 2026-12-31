package com.subx.studio.v2;

import android.content.Context;
import com.subx.studio.model.SubtitleCue;
import org.json.JSONArray;
import java.io.*;
import java.nio.charset.StandardCharsets;
import java.util.*;
import java.util.regex.*;

public class SrtAutoRepair {
    private static final Pattern TL = Pattern.compile("(\\d{1,2}:\\d{2}:\\d{2}[,\\.]\\d{1,3})\\s*-->\\s*(\\d{1,2}:\\d{2}:\\d{2}[,\\.]\\d{1,3})");

    public static List<SubtitleCue> safeParseSrt(InputStream is) throws Exception {
        ByteArrayOutputStream bos = new ByteArrayOutputStream();
        byte[] buf = new byte[16384]; int n;
        while ((n = is.read(buf)) > 0) bos.write(buf, 0, n);
        String raw = new String(bos.toByteArray(), StandardCharsets.UTF_8)
            .replace("\uFEFF", "").replace("\u0000", "").replace("\r\n", "\n").replace("\r", "\n");
        List<SubtitleCue> cues = V2Store.parseSrt(raw);
        if (cues != null && !cues.isEmpty()) return cues;
        List<SubtitleCue> out = new ArrayList<>();
        String[] lines = raw.split("\n");
        int i = 0;
        while (i < lines.length) {
            Matcher m = TL.matcher(lines[i]);
            if (m.find()) {
                long sMs = parseTs(m.group(1)), eMs = parseTs(m.group(2));
                StringBuilder tb = new StringBuilder(); i++;
                while (i < lines.length && !TL.matcher(lines[i]).find()) {
                    String l = lines[i].trim();
                    if (l.isEmpty()) { i++; break; }
                    if (l.matches("^\\d+$") && i + 1 < lines.length && TL.matcher(lines[i + 1]).find()) break;
                    if (tb.length() > 0) tb.append("\n");
                    tb.append(l); i++;
                }
                if (tb.length() > 0) {
                    int cueId = out.size() + 1;
                    if (i > 0) {
                        try {
                            String possibleId = lines[i - 1].trim();
                            if (possibleId.matches("^\\d+$")) cueId = Integer.parseInt(possibleId);
                        } catch (Exception ignored) {}
                    }
                    out.add(new SubtitleCue(cueId, sMs, eMs, tb.toString(), ""));
                }
            } else i++;
        }
        return out;
    }

    private static long parseTs(String ts) {
        try {
            List<String> p = Arrays.asList(ts.trim().replace(".", ",").split("[:,]"));
            long h = Long.parseLong(p.get(0)), m = Long.parseLong(p.get(1)), s = Long.parseLong(p.get(2));
            String ms = p.size() > 3 ? p.get(3) : "0";
            while (ms.length() < 3) ms += "0";
            return ((h * 3600L + m * 60L + s) * 1000L) + Long.parseLong(ms.substring(0, 3));
        } catch (Exception e) { return 0L; }
    }

    public static void repairCues(List<SubtitleCue> cues) {
        if (cues == null || cues.isEmpty()) return;
        cues.removeIf(c -> {
            String o = c.originalText == null ? "" : c.originalText.trim();
            String t = c.translatedText == null ? "" : c.translatedText.trim();
            return t.equalsIgnoreCase("[SKIP]") || (o.isEmpty() && t.isEmpty());
        });
        cues.sort((a, b) -> Long.compare(a.startMs, b.startMs));
        List<SubtitleCue> cl = new ArrayList<>();
        String prev = ""; long prevEnd = -1L;
        for (SubtitleCue c : cues) {
            String cur = (c.translatedText != null && !c.translatedText.trim().isEmpty()) ? c.translatedText.trim() : (c.originalText == null ? "" : c.originalText.trim());
            if (cur.equals(prev) && Math.abs(c.startMs - prevEnd) < 400L) continue;
            cl.add(c); prev = cur; prevEnd = c.endMs;
        }
        cues.clear(); cues.addAll(cl);
        for (int i = 0; i < cues.size(); i++) {
            SubtitleCue c = cues.get(i);
            if (c.startMs < 0) c.startMs = 0;
            if (c.endMs <= c.startMs) c.endMs = c.startMs + 1500L;
            if (c.endMs - c.startMs > 15000L) c.endMs = c.startMs + 10000L;
            if (i + 1 < cues.size() && c.endMs > cues.get(i + 1).startMs) c.endMs = Math.max(c.startMs + 300L, cues.get(i + 1).startMs - 50L);
            c.cueId = i + 1;
        }
    }

    private static File ckptFile(Context ctx, String id) {
        return new File(ctx.getFilesDir(), "subx_ckpt_" + (id == null ? "tmp" : id).replaceAll("[^a-zA-Z0-9_-]", "_") + ".json");
    }

    public static synchronized void saveCheckpoint(Context ctx, V2Store.JobItem job) {
        if (ctx == null || job == null || job.cues == null || job.cues.isEmpty()) return;
        try {
            JSONArray arr = new JSONArray();
            for (SubtitleCue c : job.cues) arr.put(c.toJson());
            File f = ckptFile(ctx, job.id), tmp = new File(f.getAbsolutePath() + ".tmp");
            try (FileOutputStream fos = new FileOutputStream(tmp)) { fos.write(arr.toString().getBytes(StandardCharsets.UTF_8)); fos.getFD().sync(); }
            if (!tmp.renameTo(f)) { try (FileOutputStream fos = new FileOutputStream(f)) { fos.write(arr.toString().getBytes(StandardCharsets.UTF_8)); } tmp.delete(); }
        } catch (Exception ignored) {}
    }

    public static List<SubtitleCue> loadCheckpoint(Context ctx, V2Store.JobItem job) {
        if (ctx == null || job == null) return null;
        File f = ckptFile(ctx, job.id);
        if (!f.exists()) return null;
        try {
            StringBuilder sb = new StringBuilder();
            try (BufferedReader br = new BufferedReader(new InputStreamReader(new FileInputStream(f), StandardCharsets.UTF_8))) {
                String l; while ((l = br.readLine()) != null) sb.append(l);
            }
            JSONArray arr = new JSONArray(sb.toString());
            List<SubtitleCue> list = new ArrayList<>();
            for (int i = 0; i < arr.length(); i++) list.add(SubtitleCue.fromJson(arr.getJSONObject(i)));
            return list.isEmpty() ? null : list;
        } catch (Exception e) { return null; }
    }

    public static void clearCheckpoint(Context ctx, V2Store.JobItem job) {
        try { File f = ckptFile(ctx, job.id); if (f.exists()) f.delete(); } catch (Exception ignored) {}
    }
}
