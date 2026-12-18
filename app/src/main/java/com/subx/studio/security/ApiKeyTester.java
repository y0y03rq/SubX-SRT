package com.subx.studio.security;

import java.net.HttpURLConnection;
import java.net.URL;

public class ApiKeyTester {
    public enum TestStatus { SUCCESS, INVALID, UNAUTHORIZED, RATE_LIMIT, NETWORK_ERROR }

    public static TestStatus testKey(String testEndpointUrl, String apiKey) {
        if (apiKey == null || apiKey.trim().isEmpty()) return TestStatus.INVALID;
        try {
            HttpURLConnection conn = (HttpURLConnection) new URL(testEndpointUrl).openConnection();
            conn.setRequestMethod("GET");
            conn.setConnectTimeout(10_000);
            conn.setReadTimeout(10_000);
            conn.setRequestProperty("Authorization", "Bearer " + apiKey.trim());
            int code = conn.getResponseCode();
            if (code >= 200 && code < 300) return TestStatus.SUCCESS;
            if (code == 401 || code == 403) return TestStatus.UNAUTHORIZED;
            if (code == 429) return TestStatus.RATE_LIMIT;
            return TestStatus.INVALID;
        } catch (Exception e) {
            return TestStatus.NETWORK_ERROR;
        }
    }
}
