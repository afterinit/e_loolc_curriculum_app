package com.loolc.class_app;

import android.content.Context;
import android.content.SharedPreferences;
import android.security.keystore.KeyGenParameterSpec;
import android.security.keystore.KeyProperties;
import android.util.Base64;

import org.json.JSONObject;

import java.nio.charset.StandardCharsets;
import java.security.KeyStore;

import javax.crypto.Cipher;
import javax.crypto.KeyGenerator;
import javax.crypto.SecretKey;
import javax.crypto.spec.GCMParameterSpec;

/** 使用设备密钥加密保存自动续登凭据。 */
final class CredentialVault {
    private static final String ALIAS = "loolc.schedule.credentials.v1";
    private final SharedPreferences preferences;

    CredentialVault(Context context) {
        preferences = context.getSharedPreferences("credential_vault", Context.MODE_PRIVATE);
    }

    private SecretKey key() throws Exception {
        KeyStore store = KeyStore.getInstance("AndroidKeyStore");
        store.load(null);
        if (store.containsAlias(ALIAS)) return (SecretKey) store.getKey(ALIAS, null);
        KeyGenerator generator = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore");
        generator.init(new KeyGenParameterSpec.Builder(ALIAS,
                KeyProperties.PURPOSE_ENCRYPT | KeyProperties.PURPOSE_DECRYPT)
                .setKeySize(256)
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .setRandomizedEncryptionRequired(true)
                .build());
        return generator.generateKey();
    }

    void save(JSONObject credentials) throws ApiError {
        try {
            Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
            cipher.init(Cipher.ENCRYPT_MODE, key());
            byte[] encrypted = cipher.doFinal(credentials.toString().getBytes(StandardCharsets.UTF_8));
            JSONObject payload = new JSONObject()
                    .put("iv", Base64.encodeToString(cipher.getIV(), Base64.NO_WRAP))
                    .put("data", Base64.encodeToString(encrypted, Base64.NO_WRAP));
            if (!preferences.edit().putString("credentials", payload.toString()).commit()) {
                throw new IllegalStateException("storage unavailable");
            }
        } catch (Exception exception) {
            throw new ApiError("无法安全保存登录信息，请检查设备存储后重试。", 500);
        }
    }

    JSONObject load() {
        String saved = preferences.getString("credentials", null);
        if (saved == null) return null;
        try {
            JSONObject payload = new JSONObject(saved);
            Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
            cipher.init(Cipher.DECRYPT_MODE, key(), new GCMParameterSpec(128,
                    Base64.decode(payload.getString("iv"), Base64.NO_WRAP)));
            return new JSONObject(new String(cipher.doFinal(
                    Base64.decode(payload.getString("data"), Base64.NO_WRAP)), StandardCharsets.UTF_8));
        } catch (Exception exception) {
            clear();
            return null;
        }
    }

    void clear() {
        preferences.edit().clear().commit();
    }
}
