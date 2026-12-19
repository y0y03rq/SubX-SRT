package com.subx.studio.export;

import com.subx.studio.model.SubtitleCue;
import java.io.*;
import java.nio.charset.StandardCharsets;
import java.util.*;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

public class CentralizedExportEngine {
    public enum ContentMode { ORIGINAL, THAI, BOTH }

    public static class ValidationReport {
        public final List<String> warnings = new ArrayList<>();
        public final List<String> errors = new ArrayList<>();
        public boolean isValid() { return errors.isEmpty(); }
    }

    public static ValidationReport validate(List<SubtitleCue> cues, ContentMode mode) {
        ValidationReport rep = new ValidationReport();
        if (cues == null || cues.isEmpty()) {
            rep.errors.add("ไม่มี Subtitle Cue สำหรับส่งออก");
            return rep;
        }
        long prevEnd = -1;
        for (SubtitleCue c : cues) {
            if (!c.hasValidTiming()) rep.errors.add("Cue #" + c.cueId + " มี timestamp ไม่ถูกต้อง");
            if (prevEnd > c.startMs) rep.warnings.add("Cue #" + c.cueId + " ทับซ้อนกับ cue ก่อนหน้า");
            if ((mode == ContentMode.THAI || mode == ContentMode.BOTH) && (c.translatedText == null || c.translatedText.trim().isEmpty())) {
                rep.warnings.add("Cue #" + c.cueId + " ยังไม่มีคำแปลภาษาไทย");
            }
            prevEnd = c.endMs;
        }
        return rep;
    }

    public static File exportAllToFolder(File rootOutputDir, String mediaBaseName, List<SubtitleCue> cues, boolean createZip) throws Exception {
        File mediaDir = new File(rootOutputDir, sanitize(mediaBaseName));
        File origDir = new File(mediaDir, "Original");
        File thaiDir = new File(mediaDir, "Thai");
        origDir.mkdirs(); thaiDir.mkdirs();

        writeText(new File(origDir, "original.srt"), toSrt(cues, false));
        writeText(new File(origDir, "original.vtt"), toVtt(cues, false));
        writeText(new File(origDir, "original.txt"), toTxt(cues, false));

        writeText(new File(thaiDir, "thai.srt"), toSrt(cues, true));
        writeText(new File(thaiDir, "thai.vtt"), toVtt(cues, true));
        writeText(new File(thaiDir, "thai.txt"), toTxt(cues, true));

        if (createZip) {
            File zipFile = new File(mediaDir, sanitize(mediaBaseName) + ".zip");
            try (ZipOutputStream zos = new ZipOutputStream(new FileOutputStream(zipFile))) {
                zipFolder(origDir, "Original/", zos);
                zipFolder(thaiDir, "Thai/", zos);
            }
        }
        return mediaDir;
    }

    /** Thai text when asked and available, otherwise the original (never an empty block). */
    private static String pick(SubtitleCue c, boolean thai) {
        String t = thai ? c.translatedText : c.originalText;
        if (t == null || t.trim().isEmpty()) t = c.originalText;
        return t == null ? "" : t.trim();
    }

    public static String toSrt(List<SubtitleCue> cues, boolean thai) {
        StringBuilder sb = new StringBuilder();
        int idx = 1;
        for (SubtitleCue c : cues) {
            String txt = pick(c, thai);
            if (txt.isEmpty()) continue;
            sb.append(idx++).append("\n")
              .append(fmtTime(c.startMs, ',')).append(" --> ").append(fmtTime(c.endMs, ',')).append("\n")
              .append(txt).append("\n\n");
        }
        return sb.toString();
    }

    public static String toVtt(List<SubtitleCue> cues, boolean thai) {
        StringBuilder sb = new StringBuilder("WEBVTT\n\n");
        for (SubtitleCue c : cues) {
            String txt = pick(c, thai);
            if (txt.isEmpty()) continue;
            sb.append(fmtTime(c.startMs, '.')).append(" --> ").append(fmtTime(c.endMs, '.')).append("\n")
              .append(txt).append("\n\n");
        }
        return sb.toString();
    }

    public static String toTxt(List<SubtitleCue> cues, boolean thai) {
        StringBuilder sb = new StringBuilder();
        for (SubtitleCue c : cues) { String t = pick(c, thai); if (!t.isEmpty()) sb.append(t).append("\n"); }
        return sb.toString();
    }

    private static String fmtTime(long ms, char sep) {
        long h = ms / 3600000, m = (ms % 3600000) / 60000, s = (ms % 60000) / 1000, r = ms % 1000;
        return String.format(Locale.US, "%02d:%02d:%02d%c%03d", h, m, s, sep, r);
    }

    private static String sanitize(String name) {
        String s = name == null ? "" : name.replaceAll("[\\\\/:*?\"<>|\\p{Cntrl}]", "_").trim();   // keep Thai/Japanese/Chinese letters
        return s.isEmpty() ? "subx_output" : s;
    }

    private static void writeText(File f, String content) throws Exception {
        try (FileOutputStream fos = new FileOutputStream(f)) {
            fos.write(content.getBytes(StandardCharsets.UTF_8));
        }
    }

    private static void zipFolder(File dir, String prefix, ZipOutputStream zos) throws Exception {
        File[] files = dir.listFiles();
        if (files == null) return;
        for (File f : files) {
            zos.putNextEntry(new ZipEntry(prefix + f.getName()));
            try (FileInputStream fis = new FileInputStream(f)) {
                byte[] buf = new byte[4096]; int n;
                while ((n = fis.read(buf)) > 0) zos.write(buf, 0, n);
            }
            zos.closeEntry();
        }
    }

    public static String buildSrt(java.util.List<com.subx.studio.model.SubtitleCue> cues, boolean useTranslated) {
        StringBuilder sb = new StringBuilder();
        if (cues == null) return "";
        int idx = 1;
        for (com.subx.studio.model.SubtitleCue c : cues) {
            String txt = (useTranslated && c.translatedText != null && !c.translatedText.trim().isEmpty())
                ? c.translatedText.trim()
                : (c.originalText != null ? c.originalText.trim() : "");
            if (txt.isEmpty()) continue;
            sb.append(idx++).append("\n")
              .append(formatSrtTime(c.startMs)).append(" --> ").append(formatSrtTime(c.endMs)).append("\n")
              .append(txt).append("\n\n");
        }
        return sb.toString();
    }

    private static String formatSrtTime(long ms) {
        if (ms < 0) ms = 0;
        long h = ms / 3600000;
        long m = (ms % 3600000) / 60000;
        long s = (ms % 60000) / 1000;
        long milli = ms % 1000;
        return String.format(java.util.Locale.US, "%02d:%02d:%02d,%03d", h, m, s, milli);
    }

}
