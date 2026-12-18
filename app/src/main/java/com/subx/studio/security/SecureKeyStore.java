package com.subx.studio.security;

import android.content.Context;
import android.content.SharedPreferences;
import android.security.keystore.KeyGenParameterSpec;
import android.security.keystore.KeyProperties;
import android.util.Base64;
import org.json.JSONArray;
import org.json.JSONObject;
import java.nio.charset.StandardCharsets;
import java.security.KeyStore;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import javax.crypto.Cipher;
import javax.crypto.KeyGenerator;
import javax.crypto.SecretKey;
import javax.crypto.spec.GCMParameterSpec;

public class SecureKeyStore {
    private static final String KEY_ALIAS = "SubXStudioMasterKeyV1";
    private static final String ANDROID_KEYSTORE = "AndroidKeyStore";
    private static final String PREFS_NAME = "subx_secure_keys_enc";
    private final SharedPreferences prefs;

    public static class KeyEntry {
        public String id, provider, label, keyValue;
        public boolean isActive;
        public KeyEntry(String id, String provider, String label, String keyValue, boolean isActive) {
            this.id = id; this.provider = provider; this.label = label;
            this.keyValue = keyValue; this.isActive = isActive;
        }
    }

    public SecureKeyStore(Context context) {
        this.prefs = context.getApplicationContext().getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE);
        try {
            KeyStore ks = KeyStore.getInstance(ANDROID_KEYSTORE);
            ks.load(null);
            if (!ks.containsAlias(KEY_ALIAS)) {
                KeyGenerator kg = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, ANDROID_KEYSTORE);
                kg.init(new KeyGenParameterSpec.Builder(KEY_ALIAS, KeyProperties.PURPOSE_ENCRYPT | KeyProperties.PURPOSE_DECRYPT)
                    .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                    .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                    .setKeySize(256).build());
                kg.generateKey();
            }
        } catch (Exception ignored) {}
    }

    private SecretKey getMasterKey() throws Exception {
        KeyStore ks = KeyStore.getInstance(ANDROID_KEYSTORE);
        ks.load(null);
        return (SecretKey) ks.getKey(KEY_ALIAS, null);
    }

    private String encrypt(String plain) throws Exception {
        Cipher c = Cipher.getInstance("AES/GCM/NoPadding");
        c.init(Cipher.ENCRYPT_MODE, getMasterKey());
        return Base64.encodeToString(c.getIV(), Base64.NO_WRAP) + ":" +
               Base64.encodeToString(c.doFinal(plain.getBytes(StandardCharsets.UTF_8)), Base64.NO_WRAP);
    }

    private String decrypt(String enc) throws Exception {
        String[] p = enc.split(":");
        if (p.length != 2) return "";
        Cipher c = Cipher.getInstance("AES/GCM/NoPadding");
        c.init(Cipher.DECRYPT_MODE, getMasterKey(), new GCMParameterSpec(128, Base64.decode(p[0], Base64.NO_WRAP)));
        return new String(c.doFinal(Base64.decode(p[1], Base64.NO_WRAP)), StandardCharsets.UTF_8);
    }

    public synchronized List<KeyEntry> getKeys(String provider) {
        List<KeyEntry> list = new ArrayList<>();
        String enc = prefs.getString("keys_" + provider, null);
        if (enc == null) return list;
        try {
            JSONArray arr = new JSONArray(decrypt(enc));
            for (int i = 0; i < arr.length(); i++) {
                JSONObject o = arr.getJSONObject(i);
                list.add(new KeyEntry(o.optString("id", UUID.randomUUID().toString()), provider,
                    o.optString("label", "Key " + (i + 1)), o.optString("value", ""), o.optBoolean("active", false)));
            }
        } catch (Exception ignored) {}
        return list;
    }

    public synchronized void saveKeys(String provider, List<KeyEntry> entries) {
        try {
            JSONArray arr = new JSONArray();
            for (KeyEntry e : entries) {
                JSONObject o = new JSONObject();
                o.put("id", e.id); o.put("label", e.label); o.put("value", e.keyValue); o.put("active", e.isActive);
                arr.put(o);
            }
            prefs.edit().putString("keys_" + provider, encrypt(arr.toString())).apply();
        } catch (Exception ignored) {}
    }

    public synchronized String getActiveKey(String provider) {
        for (KeyEntry e : getKeys(provider)) {
            if (e.isActive && e.keyValue != null && !e.keyValue.trim().isEmpty()) return e.keyValue.trim();
        }
        return "";
    }
}
