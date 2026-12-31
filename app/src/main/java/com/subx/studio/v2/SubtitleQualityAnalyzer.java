package com.subx.studio.v2;

import com.subx.studio.model.SubtitleCue;

import java.util.ArrayList;
import java.util.List;
import java.util.regex.Pattern;

/**
 * Deterministic SRT structure/readability checks plus a conservative detector
 * for obvious repeated text. This is not a semantic translation-quality score.
 */
public final class SubtitleQualityAnalyzer {
    private static final int MAX_LINE_CODE_POINTS = 42;
    private static final int MAX_LINES = 2;
    private static final Pattern REPEATED_TEXT = Pattern.compile("(.{2,24})\\\\1{2,}");

    private SubtitleQualityAnalyzer() {}

    public static final class Issue {
        public final int index;
        public final SubtitleCue cue;
        public final List<String> warnings;

        Issue(int index, SubtitleCue cue, List<String> warnings) {
            this.index = index;
            this.cue = cue;
            this.warnings = warnings;
        }
    }

    public static final class Report {
        public final int total;
        public final int score;
        public final int missingTranslation;
        public final int invalidTiming;
        public final int overlongLines;
        public final int tooManyLines;
        public final int repeatedText;
        public final List<Issue> issues;

        Report(int total, int score, int missingTranslation, int invalidTiming,
                int overlongLines, int tooManyLines, int repeatedText, List<Issue> issues) {
            this.total = total;
            this.score = score;
            this.missingTranslation = missingTranslation;
            this.invalidTiming = invalidTiming;
            this.overlongLines = overlongLines;
            this.tooManyLines = tooManyLines;
            this.repeatedText = repeatedText;
            this.issues = issues;
        }
    }

    public static Report analyze(List<SubtitleCue> cues) {
        int total = cues == null ? 0 : cues.size();
        int missing = 0, invalidTiming = 0, overlong = 0, tooMany = 0, repeated = 0, penalty = 0;
        List<Issue> issues = new ArrayList<>();
        if (cues != null) {
            for (int i = 0; i < cues.size(); i++) {
                SubtitleCue cue = cues.get(i);
                if (cue == null) continue;
                List<String> warnings = new ArrayList<>();
                String source = cue.originalText == null ? "" : cue.originalText.trim();
                String translated = cue.translatedText == null ? "" : cue.translatedText.trim();
                if (!cue.hasValidTiming()) {
                    invalidTiming++;
                    penalty += 8;
                    warnings.add("เวลาเริ่ม/สิ้นสุดไม่ถูกต้อง");
                }
                if (!source.isEmpty() && (translated.isEmpty() || "[SKIP]".equalsIgnoreCase(translated))) {
                    missing++;
                    penalty += 12;
                    warnings.add("ยังไม่มีคำแปล");
                }
                String text = translated.isEmpty() || "[SKIP]".equalsIgnoreCase(translated) ? source : translated;
                String[] lines = text.split("\\\\R", -1);
                if (lines.length > MAX_LINES) {
                    tooMany++;
                    penalty += 4;
                    warnings.add("มี " + lines.length + " บรรทัด (แนะนำไม่เกิน 2)");
                }
                boolean longLine = false;
                for (String line : lines) {
                    if (line.codePointCount(0, line.length()) > MAX_LINE_CODE_POINTS) {
                        longLine = true;
                        break;
                    }
                }
                if (longLine) {
                    overlong++;
                    penalty += 3;
                    warnings.add("มีบรรทัดยาวเกิน " + MAX_LINE_CODE_POINTS + " ตัวอักษร");
                }
                if (!translated.isEmpty() && !"[SKIP]".equalsIgnoreCase(translated) && hasObviousRepetition(translated)) {
                    repeated++;
                    penalty += 8;
                    warnings.add("ข้อความซ้ำผิดปกติ");
                }
                if (!warnings.isEmpty()) issues.add(new Issue(i, cue, warnings));
            }
        }
        int score = total == 0 ? 100 : Math.max(0, 100 - (int) Math.round(penalty * 100.0 / (total * 35.0)));
        return new Report(total, score, missing, invalidTiming, overlong, tooMany, repeated, issues);
    }

    private static boolean hasObviousRepetition(String value) {
        // Ignore whitespace and punctuation so "คำ... คำ... คำ..." is detectable.
        String compact = value.toLowerCase(java.util.Locale.ROOT)
                .replaceAll("[\\\\p{Punct}\\\\p{P}\\\\p{Z}\\\\s…]+", "");
        return compact.length() >= 6 && REPEATED_TEXT.matcher(compact).find();
    }
}
