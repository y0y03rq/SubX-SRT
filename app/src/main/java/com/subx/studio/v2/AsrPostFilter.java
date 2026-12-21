package com.subx.studio.v2;

import com.subx.studio.model.SubtitleCue;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.regex.Pattern;

public class AsrPostFilter {

    private static final Pattern PUNCT_ONLY = Pattern.compile("^[\\s\\.。,、\\?？!！…\\-~—_♪♫]+$");
    // ตัดคำหลอนคลาสสิกของ Whisper (YouTube outro / เครดิตซับ / สัญลักษณ์ดนตรี)
    private static final Pattern WHISPER_HALLUCINATION = Pattern.compile(
        "(?i)(ご視聴ありがとう|チャンネル登録|高評価|字幕作成|提供でお送り|最後までご覧|" +
        "thank you for watching|thanks for watching|please subscribe|amara\\.org|subtitles by|translated by|" +
        "ขอบคุณที่รับชม|กดติดตาม|กดไลค์|^[\\(\\[（【](?:音楽|拍手|笑|music|applause|laughter|silence)[\\)\\]）】]$)"
    );
    // ตัดเสียงคราง/ลมหายใจสั้นๆ เช่น あー, あっ, んっ, はぁ, ふぅ, うっ, おっ, …… (ไม่ตัดคำพูดจริงเช่น はい, いや, いいよ)
    private static final Pattern VOCAL_MOAN_ONLY = Pattern.compile(
        "^[あぁうぅおぉんっアァウゥオォンッー〜~…\\.。,、!！\\?？\\s]+$"
    );
    private static final Pattern BREATH_SIGH = Pattern.compile(
        "^(?:(?:はぁ|はあ|はっ|ふぅ|ふう|ふっ|ひっ|ひぃ|やぁ|やっ|あん|んあ|あっ|うっ|おっ|んっ|嗯|啊|哦|唔|응|아|으)[ー〜~っ…\\.。,、!！\\?？\\s]*){1,5}$"
    );
    private static final Pattern LATIN_SHORT = Pattern.compile("^[A-Za-z0-9\\s\\.。,!\\?]{1,12}$");

    private static final Set<String> HALLUCINATIONS = new HashSet<>(Arrays.asList(
        "the", "the.", "i", "i.", "yeah", "yeah.", "yeah。", "okay", "okay.", "okay。",
        "ok", "ok.", "oh", "oh.", "oh。", "no", "no.", "but", "but.", "so", "so.",
        "all", "all.", "yes", "yes.", "yes。", "m", "m.", "h", "h.", "w", "w.", "b", "b。",
        "a", "a.", "um", "um.", "uh", "uh.", "hmm", "hmm.", "thank you.", "thanks."
    ));

    public static boolean isSilentChunk(float[] pcm, int sampleRate) {
        return isSilentChunk(pcm, sampleRate, 0.008f);
    }

    public static boolean isSilentChunk(float[] pcm, int sampleRate, float threshold) {
        if (pcm == null || pcm.length < (sampleRate / 4)) return true;
        double sumSq = 0.0;
        for (float v : pcm) sumSq += (double) v * v;
        return Math.sqrt(sumSq / pcm.length) < threshold;
    }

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
            if (PUNCT_ONLY.matcher(t).matches()) continue;
            if (WHISPER_HALLUCINATION.matcher(t).find()) continue;
            if (VOCAL_MOAN_ONLY.matcher(t).matches()) continue;
            if (BREATH_SIGH.matcher(t).matches()) continue;
            if (HALLUCINATIONS.contains(t.toLowerCase())) continue;
            if (nonLatinTarget && LATIN_SHORT.matcher(t).matches()) continue;
            if (t.equals(prevText) && prevEnd >= 0 && (c.startMs - prevEnd) < 1500) continue;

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

        // indexed by list order
        return filtered;
    }
}
