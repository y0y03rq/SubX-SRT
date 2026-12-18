package com.subx.studio.model;

import org.json.JSONException;
import org.json.JSONObject;

public class SubtitleCue {
    public int cueId;
    public long startMs;
    public long endMs;
    public String originalText;
    public String translatedText;

    public SubtitleCue(int cueId, long startMs, long endMs, String originalText, String translatedText) {
        this.cueId = cueId;
        this.startMs = Math.max(0, startMs);
        this.endMs = Math.max(this.startMs, endMs);
        this.originalText = originalText != null ? originalText : "";
        this.translatedText = translatedText != null ? translatedText : "";
    }

    public void shift(long deltaMs) { this.startMs = Math.max(0, this.startMs + deltaMs); this.endMs = Math.max(this.startMs, this.endMs + deltaMs); }

    public boolean hasValidTiming() {
        return startMs >= 0 && endMs > startMs;
    }

    public JSONObject toJson() throws JSONException {
        JSONObject obj = new JSONObject();
        obj.put("cueId", cueId);
        obj.put("startMs", startMs);
        obj.put("endMs", endMs);
        obj.put("originalText", originalText);
        obj.put("translatedText", translatedText);
        return obj;
    }

    public static SubtitleCue fromJson(JSONObject obj) {
        return new SubtitleCue(
            obj.optInt("cueId", 0),
            obj.optLong("startMs", 0L),
            obj.optLong("endMs", 0L),
            obj.optString("originalText", ""),
            obj.optString("translatedText", "")
        );
    }
}
