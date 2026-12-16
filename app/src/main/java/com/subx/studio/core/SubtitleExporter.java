package com.subx.studio.core;

import com.subx.studio.model.SubtitleCue;
import com.subx.studio.model.SubtitleStyle;

import java.util.List;
import java.util.Locale;

public class SubtitleExporter {

    public enum Format { SRT, VTT, TXT }
    public enum Mode { ORIGINAL, THAI, DUAL }

    public static String export(List<SubtitleCue> cues, Format format, Mode mode, SubtitleStyle style) {
        StringBuilder sb = new StringBuilder();
        if (format == Format.VTT) {
            sb.append("WEBVTT\n\n");
            if (style != null) {
                sb.append("STYLE\n::cue {\n")
                  .append("  color: ").append(style.textColor).append(";\n")
                  .append("  background-color: ").append(style.bgColorRgba).append(";\n")
                  .append("  font-family: ").append(style.fontFamily).append(";\n")
                  .append("  font-size: ").append(style.fontSizePx).append("px;\n")
                  .append("  text-shadow: ").append(style.textShadow).append(";\n")
                  .append("}\n\n");
            }
        }

        for (int i = 0; i < cues.size(); i++) {
            SubtitleCue c = cues.get(i);
            String text = pickText(c, mode);
            if (format == Format.TXT) {
                sb.append(text).append("\n");
            } else if (format == Format.SRT) {
                sb.append(i + 1).append("\n")
                  .append(formatTime(c.startMs, ',')).append(" --> ").append(formatTime(c.endMs, ',')).append("\n")
                  .append(text).append("\n\n");
            } else {
                sb.append(formatTime(c.startMs, '.')).append(" --> ").append(formatTime(c.endMs, '.')).append("\n")
                  .append(text).append("\n\n");
            }
        }
        return sb.toString();
    }

    private static String pickText(SubtitleCue c, Mode mode) {
        if (mode == Mode.ORIGINAL) return c.originalText != null ? c.originalText : "";
        if (mode == Mode.THAI) return c.translatedText != null && !c.translatedText.isEmpty() ? c.translatedText : c.originalText;
        String orig = c.originalText != null ? c.originalText : "";
        String th = c.translatedText != null ? c.translatedText : "";
        return th.isEmpty() ? orig : (orig + "\n" + th);
    }

    public static String formatTime(long ms, char millisSep) {
        long hours = ms / 3_600_000;
        long minutes = (ms % 3_600_000) / 60_000;
        long seconds = (ms % 60_000) / 1_000;
        long millis = ms % 1_000;
        return String.format(Locale.US, "%02d:%02d:%02d%c%03d", hours, minutes, seconds, millisSep, millis);
    }
}
