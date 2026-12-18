package com.subx.studio.transcribe;

import org.json.JSONException;
import org.json.JSONObject;

public class AsrBenchmarkMetrics {
    public long audioDurationMs, inputFileSizeBytes;
    public String codec = "unknown", modelVariant = "sensevoice-int8";
    public int sampleRate = 16000, channelCount = 1, cpuThreads = 4;
    public long decodeTimeMs, vadTimeMs, inferenceTimeMs, mergeTimeMs, endToEndTimeMs;

    public double getRtf() {
        return audioDurationMs > 0 ? (double) endToEndTimeMs / (double) audioDurationMs : 0.0;
    }

    public JSONObject toJson() throws JSONException {
        JSONObject o = new JSONObject();
        o.put("audioDurationMs", audioDurationMs);
        o.put("codec", codec);
        o.put("cpuThreads", cpuThreads);
        o.put("decodeTimeMs", decodeTimeMs);
        o.put("vadTimeMs", vadTimeMs);
        o.put("inferenceTimeMs", inferenceTimeMs);
        o.put("mergeTimeMs", mergeTimeMs);
        o.put("endToEndTimeMs", endToEndTimeMs);
        o.put("rtf", Math.round(getRtf() * 10000.0) / 10000.0);
        return o;
    }
}
