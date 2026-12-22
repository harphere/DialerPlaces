package com.harphere.dialerplaces;

import android.content.Context;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.security.keystore.KeyGenParameterSpec;
import android.security.keystore.KeyProperties;
import android.util.Base64;
import java.security.KeyStore;
import java.security.MessageDigest;
import java.time.YearMonth;
import java.util.Locale;
import javax.crypto.Cipher;
import javax.crypto.KeyGenerator;
import javax.crypto.SecretKey;
import javax.crypto.spec.GCMParameterSpec;

final class Config {
    static final int MAX_MONTH = 300, MAX_DAY = 30;
    private static final String ALIAS = "dialerplaces_api_key";
    static SharedPreferences prefs(Context c) { return c.getSharedPreferences("config", Context.MODE_PRIVATE); }
    static SecretKey key() throws Exception {
        KeyStore ks = KeyStore.getInstance("AndroidKeyStore");
        ks.load(null);
        if (!ks.containsAlias(ALIAS)) {
            KeyGenerator gen = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore");
            gen.init(new KeyGenParameterSpec.Builder(ALIAS, KeyProperties.PURPOSE_ENCRYPT | KeyProperties.PURPOSE_DECRYPT)
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM).setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE).setKeySize(256).build());
            gen.generateKey();
        }
        return (SecretKey) ks.getKey(ALIAS, null);
    }
    static void store(Context c, String value, boolean enabled, int limit, boolean prefix) throws Exception {
        SharedPreferences.Editor e = prefs(c).edit();
        if (!value.isEmpty()) {
            Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
            cipher.init(Cipher.ENCRYPT_MODE, key());
            e.putString("secret", Base64.encodeToString(cipher.doFinal(value.getBytes(java.nio.charset.StandardCharsets.UTF_8)), Base64.NO_WRAP))
             .putString("iv", Base64.encodeToString(cipher.getIV(), Base64.NO_WRAP));
        }
        if (!e.putBoolean("enabled", enabled).putBoolean("prefix", prefix)
                .putInt("limit", Math.max(1, Math.min(MAX_MONTH, limit))).commit()) throw new IllegalStateException("Settings save failed");
    }
    static String secret(Context c) throws Exception {
        SharedPreferences p = prefs(c);
        String enc = p.getString("secret", "");
        if (enc.isEmpty()) return "";
        Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
        cipher.init(Cipher.DECRYPT_MODE, key(), new GCMParameterSpec(128, Base64.decode(p.getString("iv", ""), Base64.NO_WRAP)));
        return new String(cipher.doFinal(Base64.decode(enc, Base64.NO_WRAP)), java.nio.charset.StandardCharsets.UTF_8);
    }
    static boolean enabled(Context c) { return prefs(c).getBoolean("enabled", false) && prefs(c).contains("secret"); }
    static synchronized boolean reserve(Context c) {
        SharedPreferences p = prefs(c);
        String month = YearMonth.now(java.time.ZoneOffset.UTC).toString(), day = java.time.LocalDate.now(java.time.ZoneOffset.UTC).toString();
        int m = month.equals(p.getString("month", "")) ? p.getInt("used", 0) : 0;
        int d = day.equals(p.getString("day", "")) ? p.getInt("daily", 0) : 0;
        if (m >= Math.min(MAX_MONTH,p.getInt("limit", 100)) || d >= MAX_DAY) return false;
        return p.edit().putString("month", month).putInt("used", m+1).putString("day", day).putInt("daily", d+1).commit();
    }
    static int used(Context c) {
        SharedPreferences p = prefs(c);
        return YearMonth.now(java.time.ZoneOffset.UTC).toString().equals(p.getString("month", "")) ? p.getInt("used", 0) : 0;
    }
    static String fingerprint(Context c) throws Exception {
        byte[] cert = c.getPackageManager().getPackageInfo(c.getPackageName(), PackageManager.GET_SIGNING_CERTIFICATES)
                .signingInfo.getApkContentsSigners()[0].toByteArray();
        byte[] hash = MessageDigest.getInstance("SHA-1").digest(cert);
        StringBuilder sb = new StringBuilder();
        for(byte b:hash) sb.append(String.format(Locale.ROOT,"%02X",b & 255));
        return sb.toString();
    }
    private Config(){}
}
