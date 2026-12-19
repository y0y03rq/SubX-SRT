package com.subx.studio.export;

import android.content.Context;
import android.net.Uri;
import com.subx.studio.model.SubtitleCue;
import java.io.*;
import java.nio.charset.StandardCharsets;
import java.util.*;
import java.util.regex.*;

public class SubtitleImporter {
    private static final Pattern TIME_PATTERN = Pattern.compile(
        "(?:(\\d{1,2}):)?(\\d{1,2}):(\\d{2})[,.](\\d{1,3})\\s*-->\\s*(?:(\\d{1,2}):)?(\\d{1,2}):(\\d{2})[,.](\\d{1,3})"
    );

    public static List<SubtitleCue> importFromUri(Context context, Uri uri) throws Exception {
        List<SubtitleCue> cues = new ArrayList<>();
        InputStream is = context.getContentResolver().openInputStream(uri);
        if (is == null) throw new IOException("เปิดไฟล์ซับไม่ได้");
        final String text;
        try { text = com.subx.studio.core.TextDecoding.decode(is); } finally { is.close(); }   // UTF-8/16 BOM, falls back to Windows-874 (Thai)
        try (BufferedReader br = new BufferedReader(new StringReader(text))) {
            String line;
            long startMs = -1, endMs = -1;
            StringBuilder textBuf = new StringBuilder();
            int nextId = 1;
            while ((line = br.readLine()) != null) {
                line = line.replace("\uFEFF", "").trim();
                if (line.equalsIgnoreCase("WEBVTT")) continue;
                Matcher m = TIME_PATTERN.matcher(line);
                if (m.find()) {
                    // a file with no blank line between cues leaves the NEXT cue's index number at the end of this body
                    stripTrailingIndexLine(textBuf);
                    if (startMs >= 0 && textBuf.length() > 0)
                        cues.add(new SubtitleCue(nextId++, startMs, endMs, textBuf.toString().trim(), ""));
                    startMs = toMs(m.group(1), m.group(2), m.group(3), m.group(4));
                    endMs = toMs(m.group(5), m.group(6), m.group(7), m.group(8));
                    textBuf.setLength(0);
                } else if (line.isEmpty()) {
                    if (startMs >= 0 && textBuf.length() > 0) {
                        cues.add(new SubtitleCue(nextId++, startMs, endMs, textBuf.toString().trim(), ""));
                        startMs = -1; endMs = -1; textBuf.setLength(0);
                    }
                } else if (startMs >= 0) {
                    if (textBuf.length() > 0) textBuf.append("\n");
                    textBuf.append(line.replaceAll("<[^>]+>", ""));
                }
            }
            if (startMs >= 0 && textBuf.length() > 0)
                cues.add(new SubtitleCue(nextId, startMs, endMs, textBuf.toString().trim(), ""));
        }
        return cues;
    }

    private static void stripTrailingIndexLine(StringBuilder sb) {
        int nl = sb.lastIndexOf("\n");
        String last = (nl >= 0 ? sb.substring(nl + 1) : sb.toString()).trim();
        if (!last.isEmpty() && last.length() <= 6 && last.matches("\\d+")) {
            if (nl >= 0) sb.setLength(nl); else sb.setLength(0);
        }
    }

    private static long toMs(String h, String m, String s, String ms) {
        long hours = (h != null && !h.isEmpty()) ? Long.parseLong(h) : 0L;
        StringBuilder frac = new StringBuilder(ms);
        while (frac.length() < 3) frac.append('0');      // "1,5" means 500 ms
        return ((hours * 3600L) + (Long.parseLong(m) * 60L) + Long.parseLong(s)) * 1000L + Long.parseLong(frac.toString());
    }
}
