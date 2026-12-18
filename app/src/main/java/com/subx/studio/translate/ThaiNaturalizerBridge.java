package com.subx.studio.translate;

import com.subx.studio.model.SubtitleCue;
import java.util.List;

public class ThaiNaturalizerBridge {
    public static String polish(String thaiText) {
        if (thaiText == null || thaiText.trim().isEmpty()) return "";
        String s = thaiText.trim();
        s = s.replaceAll("^[\"'“”]+|[\"'“”]+$", "").trim();
        s = s.replaceAll("\\s{2,}", " ");
        s = s.replace(" ครับ", "ครับ").replace(" ค่ะ", "ค่ะ").replace(" นะคะ", "นะคะ");
        return s;
    }

    public static void polishAll(List<SubtitleCue> cues) {
        if (cues == null) return;
        for (SubtitleCue c : cues) {
            if (c.translatedText != null && !c.translatedText.isEmpty()) {
                c.translatedText = polish(c.translatedText);
            }
        }
    }
}
