package com.subx.studio.v2;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

import com.subx.studio.model.SubtitleCue;

import org.junit.Test;

import java.util.Arrays;
import java.util.Collections;

public class SubtitleQualityAnalyzerTest {
    @Test
    public void cleanCueGetsFullStructuralScore() {
        SubtitleCue cue = new SubtitleCue(1, 1000L, 2500L, "Hello", "สวัสดี");
        SubtitleQualityAnalyzer.Report report = SubtitleQualityAnalyzer.analyze(Collections.singletonList(cue));
        assertEquals(100, report.score);
        assertEquals(0, report.issues.size());
    }

    @Test
    public void missingTranslationAndInvalidTimingAreReported() {
        SubtitleCue cue = new SubtitleCue(2, 3000L, 2000L, "Good morning", "");
        SubtitleQualityAnalyzer.Report report = SubtitleQualityAnalyzer.analyze(Collections.singletonList(cue));
        assertEquals(1, report.missingTranslation);
        assertEquals(1, report.invalidTiming);
        assertTrue(report.score < 100);
        assertEquals(1, report.issues.size());
    }

    @Test
    public void longAndMultiLineSubtitleIsFlagged() {
        String longLine = "ก".repeat(50);
        SubtitleCue cue = new SubtitleCue(3, 1000L, 3000L, "Source", longLine + "\nบรรทัดสอง\nบรรทัดสาม");
        SubtitleQualityAnalyzer.Report report = SubtitleQualityAnalyzer.analyze(Collections.singletonList(cue));
        assertEquals(1, report.overlongLines);
        assertEquals(1, report.tooManyLines);
        assertEquals(1, report.issues.size());
    }

    @Test
    public void repeatedTranslatedTextIsFlagged() {
        SubtitleCue cue = new SubtitleCue(4, 1000L, 3000L, "Hello", "แฮ็ก... แฮ็ก... แฮ็ก... แฮ็ก...");
        SubtitleQualityAnalyzer.Report report = SubtitleQualityAnalyzer.analyze(Collections.singletonList(cue));
        assertEquals(1, report.repeatedText);
        assertTrue(report.issues.get(0).warnings.contains("ข้อความซ้ำผิดปกติ"));
    }

    @Test
    public void emptyListHasNeutralScore() {
        SubtitleQualityAnalyzer.Report report = SubtitleQualityAnalyzer.analyze(Collections.emptyList());
        assertEquals(100, report.score);
        assertEquals(0, report.total);
    }
}
