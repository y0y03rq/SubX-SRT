package com.subx.studio.export;

import android.content.Context;
import android.net.Uri;

import com.subx.studio.model.SubtitleCue;

import java.io.BufferedReader;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

public class SubtitleImporter {
    private static final Pattern TIME_PATTERN = Pattern.compile(
        "(?:(\\d{1,2}):)?(\\d{2}):(\\d{2})[,.](\\d{3})\\s*-->\\s*(?:(\\d{1,2}):)?(\\d{2}):(\\d{2})[,.](\\d{3})"
    );

    public static List<SubtitleCue> importFromUri(Context context, Uri uri) throws Exception {
        List<SubtitleCue> cues = new ArrayList<>();
        try (InputStream is = context.getContentResolver().openInputStream(uri);
             BufferedReader br = new BufferedReader(new InputStreamReader(is, StandardCharsets.UTF_8))) {
            String line;
            long startMs = -1, endMs = -1;
            StringBuilder textBuf = new StringBuilder();
            int nextId = 1;

            while ((line = br.readLine()) != null) {
                line = line.replace("\uFEFF", "").trim();
                if (line.equalsIgnoreCase("WEBVTT")) continue;

                Matcher m = TIME_PATTERN.matcher(line);
                if (m.find()) {
                    if (startMs >= 0 && textBuf.length() > 0) {
                        cues.add(new SubtitleCue(nextId++, startMs, endMs, textBuf.toString().trim(), ""));
                    }
                    startMs = toMs(m.group(1), m.group(2), m.group(3), m.group(4));
                    endMs = toMs(m.group(5), m.group(6), m.group(7), m.group(8));
                    textBuf.setLength(0);
                } else if (line.isEmpty()) {
                    if (startMs >= 0 && textBuf.length() > 0) {
                        cues.add(new SubtitleCue(nextId++, startMs, endMs, textBuf.toString().trim(), ""));
                        startMs = -1;
                        endMs = -1;
                        textBuf.setLength(0);
                    }
                } else if (startMs >= 0) {
                    if (textBuf.length() > 0) textBuf.append("\n");
                    textBuf.append(line.replaceAll("<[^>]+>", ""));
                }
            }
            if (startMs >= 0 && textBuf.length() > 0) {
                cues.add(new SubtitleCue(nextId, startMs, endMs, textBuf.toString().trim(), ""));
            }
        }
        return cues;
    }

    private static long toMs(String h, String m, String s, String ms) {
        long hours = (h != null && !h.isEmpty()) ? Long.parseLong(h) : 0L;
        long mins = Long.parseLong(m);
        long secs = Long.parseLong(s);
        long millis = Long.parseLong(ms);
        return ((hours * 3600L) + (mins * 60L) + secs) * 1000L + millis;
    }
}
