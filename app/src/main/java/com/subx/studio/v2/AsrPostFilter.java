package com.subx.studio.v2;

import com.subx.studio.model.SubtitleCue;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.regex.Pattern;

/**
 * ตัวกรองซับหลอนและช่วงเงียบสำหรับ SenseVoice / Whisper:
 * 1) RMS Silence Gate: ข้ามท่อนเสียงที่เงียบก่อนส่งเข้าโมเดล
 * 2) Hallucination Filter: ตัดจุด (., 。) และคำอังกฤษหลอน (The., I., Yeah., Okay.)
 * 3) Boundary Merger: รวมคิวที่ถูกหั่นขาดตรงรอยต่อ 10 วินาที
 */
public class AsrPostFilter {

    private static final Pattern PUNCT_ONLY = Pattern.compile("^[\\s\\.。,、\\?？!！…\\-~—_]+$");
    private static final Pattern LATIN_SHORT = Pattern.compile("^[A-Za-z0-9\\s\\.。,!\\?]{1,12}$");

    private static final Set<String> HALLUCINATIONS = new HashSet<>(Arrays.asList(
        "the", "the.", "i", "i.", "yeah", "yeah.", "yeah。", "okay", "okay.", "okay。",
        "ok", "ok.", "oh", "oh.", "oh。", "no", "no.", "but", "but.", "so", "so.",
        "all", "all.", "yes", "yes.", "yes。", "m", "m.", "h", "h.", "w", "w.", "b", "b。",
        "a", "a.", "um", "um.", "uh", "uh.", "hmm", "hmm.", "thank you.", "thanks."
    ));

    /**
     * ตรวจความดังเสียง (RMS) — คืนค่า true หากท่อนเสียงเงียบเกินไปหรือสั้นเกินไป (ควรข้าม)
     */
    public static boolean isSilentChunk(float[] pcm, int sampleRate) {
        if (pcm == null || pcm.length < (sampleRate / 4)) return true; // สั้นกว่า 250ms ข้ามเลย
        double sumSq = 0.0;
        for (float v : pcm) sumSq += (double) v * v;
        double rms = Math.sqrt(sumSq / pcm.length);
        return rms < 0.008; // ต่ำกว่าเกณฑ์เสียงพูด (เสียงซ่า/พื้นหลังเงียบ)
    }

    /**
     * กรองขยะหลังถอดเสียง + รวมคิวที่โดนหั่นตรงรอยต่อ + รันเลขคิวใหม่ 1..N
     */
    public static List<SubtitleCue> clean(List<SubtitleCue> raw, String sourceLang) {
        List<SubtitleCue> filtered = new ArrayList<>();
        if (raw == null || raw.isEmpty()) return filtered;

        boolean nonLatinTarget = "ja".equalsIgnoreCase(sourceLang)
            || "zh".equalsIgnoreCase(sourceLang)
            || "ko".equalsIgnoreCase(sourceLang);

        String prevText = "";
        long prevEnd = -1;

        for (SubtitleCue c : raw) {
            if (c == null || c.originalText == null) continue;
            String t = c.originalText.trim();
            if (t.isEmpty()) continue;

            // 1. ตัดบรรทัดที่มีแต่เครื่องหมายวรรคตอน (. / 。 / ?)
            if (PUNCT_ONLY.matcher(t).matches()) continue;

            // 2. ตัดคำอังกฤษหลอนที่เกิดตอนเงียบ (The., I., Yeah., Okay.)
            String low = t.toLowerCase();
            if (HALLUCINATIONS.contains(low)) continue;

            // 3. หากเลือกภาษาต้นฉบับเป็น ญี่ปุ่น/จีน/เกาหลี ให้ตัดขยะตัวอักษรละตินสั้นๆ ทิ้งทั้งหมด
            if (nonLatinTarget && LATIN_SHORT.matcher(t).matches()) continue;

            // 4. กันคิวซ้ำติดกันภายใน 1.5 วินาที
            if (t.equals(prevText) && prevEnd >= 0 && (c.startMs - prevEnd) < 1500) continue;

            // 5. รวมประโยคที่ถูกหั่นขาดตรงรอยต่อ (ช่องว่าง < 180ms และยังไม่จบประโยค)
            if (!filtered.isEmpty()) {
                SubtitleCue last = filtered.get(filtered.size() - 1);
                long gap = c.startMs - last.endMs;
                long mergedDur = c.endMs - last.startMs;
                boolean endsClean = last.originalText.endsWith("。") || last.originalText.endsWith(".")
                    || last.originalText.endsWith("?") || last.originalText.endsWith("？")
                    || last.originalText.endsWith("!") || last.originalText.endsWith("！");
                if (gap >= 0 && gap <= 180 && !endsClean && mergedDur <= 6500
                    && (last.originalText.length() + t.length()) <= 45) {
                    last.endMs = c.endMs;
                    last.originalText = last.originalText + " " + t;
                    prevText = last.originalText;
                    prevEnd = last.endMs;
                    continue;
                }
            }

            filtered.add(new SubtitleCue(filtered.size() + 1, c.startMs, c.endMs, t, c.translatedText == null ? "" : c.translatedText));
            prevText = t;
            prevEnd = c.endMs;
        }

        // รันเลขคิวใหม่ให้ต่อเนื่อง 1..N
        for (int i = 0; i < filtered.size(); i++) {
            filtered.get(i).index = i + 1;
        }
        return filtered;
    }
}
