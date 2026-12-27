package com.rsevora.reddeck;

import android.content.Context;
import android.content.SharedPreferences;
import android.security.keystore.KeyGenParameterSpec;
import android.security.keystore.KeyProperties;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.KeyStore;
import java.util.Arrays;
import java.util.Base64;
import javax.crypto.Cipher;
import javax.crypto.KeyGenerator;
import javax.crypto.SecretKey;
import javax.crypto.spec.GCMParameterSpec;
import org.json.JSONException;
import org.json.JSONObject;

/** Keeps the paired PC, encrypted with a key that cannot leave this phone. */
final class Safe {
    private static final String NAME = "red-deck";
    private final SharedPreferences prefs;

    Safe(Context c) {
        prefs = c.getSharedPreferences("pc", Context.MODE_PRIVATE);
    }

    private static SecretKey key() throws GeneralSecurityException, java.io.IOException {
        KeyStore ks = KeyStore.getInstance("AndroidKeyStore");
        ks.load(null);
        SecretKey k = (SecretKey) ks.getKey(NAME, null);
        if (k != null) return k;
        KeyGenerator g = KeyGenerator.getInstance("AES", "AndroidKeyStore");
        g.init(new KeyGenParameterSpec.Builder(NAME, KeyProperties.PURPOSE_ENCRYPT | KeyProperties.PURPOSE_DECRYPT)
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .setKeySize(256)
                .build());
        return g.generateKey();
    }

    boolean save(Link.Pc pc) {
        try {
            Cipher c = Cipher.getInstance("AES/GCM/NoPadding");
            c.init(Cipher.ENCRYPT_MODE, key());
            byte[] iv = c.getIV();
            byte[] data = c.doFinal(pc.json().toString().getBytes(StandardCharsets.UTF_8));
            byte[] all = Arrays.copyOf(iv, iv.length + data.length);
            System.arraycopy(data, 0, all, iv.length, data.length);
            return prefs.edit().putString("pc", Base64.getEncoder().encodeToString(all)).commit();
        } catch (GeneralSecurityException | java.io.IOException | JSONException e) {
            return false;
        }
    }

    Link.Pc load() {
        String s = prefs.getString("pc", null);
        if (s == null) return null;
        try {
            byte[] all = Base64.getDecoder().decode(s);
            Cipher c = Cipher.getInstance("AES/GCM/NoPadding");
            c.init(Cipher.DECRYPT_MODE, key(), new GCMParameterSpec(128, all, 0, 12));
            byte[] data = c.doFinal(all, 12, all.length - 12);
            return Link.Pc.fromJson(new JSONObject(new String(data, StandardCharsets.UTF_8)));
        } catch (GeneralSecurityException | java.io.IOException | JSONException | IllegalArgumentException e) {
            return null; // unreadable means pairing again
        }
    }

    void clear() {
        prefs.edit().remove("pc").apply();
    }
}
