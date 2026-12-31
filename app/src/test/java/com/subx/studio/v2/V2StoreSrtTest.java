package com.subx.studio.v2;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

import com.subx.studio.model.SubtitleCue;

import org.junit.Test;

import java.io.ByteArrayInputStream;
import java.nio.charset.StandardCharsets;
import java.util.List;

public class V2StoreSrtTest {

    private static final String INPUT =
        "7\n" +
        "00:00:01,000 --> 00:00:02,000\n" +
        "Hello there\n\n" +
        "9\n" +
        "00:00:02,500 --> 00:00:03,250\n" +
        "Goodbye\n";

    @Test
    public void parseSrtPreservesCueIdsAndTimes() {
        List<SubtitleCue> cues = V2Store.parseSrt(INPUT);
        assertEquals(2, cues.size());
        assertEquals(7, cues.get(0).cueId);
        assertEquals(9, cues.get(1).cueId);
        assertEquals(1000L, cues.get(0).startMs);
        assertEquals(2000L, cues.get(0).endMs);
        assertEquals(2500L, cues.get(1).startMs);
        assertEquals(3250L, cues.get(1).endMs);
    }

    @Test
    public void skipTranslationFallsBackToSourceWithoutDroppingCue() {
        List<SubtitleCue> cues = V2Store.parseSrt(INPUT);
        cues.get(0).translatedText = "[SKIP]";
        cues.get(1).translatedText = "ลาก่อน";
        String output = V2Store.buildSubtitleText(cues, "thai", "srt");
        assertTrue(output.contains("7\n00:00:01,000 --> 00:00:02,000\nHello there"));
        assertTrue(output.contains("9\n00:00:02,500 --> 00:00:03,250\nลาก่อน"));
        assertEquals(3, output.split("-->").length);
    }

    @Test
    public void safeParserDoesNotRewriteCueTimes() throws Exception {
        List<SubtitleCue> cues = SrtAutoRepair.safeParseSrt(
            new ByteArrayInputStream(INPUT.getBytes(StandardCharsets.UTF_8)));
        assertEquals(2, cues.size());
        assertEquals(7, cues.get(0).cueId);
        assertEquals(9, cues.get(1).cueId);
        assertEquals(3250L, cues.get(1).endMs);
    }
}
