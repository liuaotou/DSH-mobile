package com.deepseek.dshmobile;

import android.content.Context;
import android.content.SharedPreferences;
import android.os.Build;
import android.security.keystore.KeyGenParameterSpec;
import android.security.keystore.KeyProperties;
import android.util.Base64;
import android.util.Log;

import org.json.JSONObject;

import java.nio.charset.StandardCharsets;
import java.security.KeyStore;

import javax.crypto.Cipher;
import javax.crypto.KeyGenerator;
import javax.crypto.SecretKey;
import javax.crypto.spec.GCMParameterSpec;

/**
 * T-35：设备令牌的落盘（Android Keystore + AES/GCM）。
 *
 * 为什么不能放 SharedPreferences 明文：设备令牌等于「长期登录凭证」，
 * 拿到就能换 Host 的登录 URL。这里用 AndroidKeyStore 里的不可导出 AES-256 密钥
 * 加密整个 JSON（baseUrl/deviceId/token/name），SharedPreferences 只存 Base64 密文。
 *
 * 兼容：minSdk=22，KeyGenParameterSpec 要 23；22 上退化为明文 base64（带 `plain:` 前缀），
 * 并在日志里告警。真机（Android 17）走加密路径。
 *
 * 验收：`adb shell run-as com.deepseek.dshmobile cat shared_prefs/dshm_device.xml`
 * 只能看到 blob 的 Base64，搜不到 token 原文。
 */
final class DeviceTokenStore {

    private static final String TAG = "DshmDevice";
    private static final String PREFS = "dshm_device";
    private static final String KEY_BLOB = "blob";
    private static final String KEY_ALIAS = "dshm.device.token";
    private static final byte VERSION = 1;

    private DeviceTokenStore() {}

    private static SharedPreferences prefs(Context c) {
        return c.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
    }

    private static boolean useKeystore() {
        return Build.VERSION.SDK_INT >= Build.VERSION_CODES.M;
    }

    private static SecretKey key() throws Exception {
        KeyStore ks = KeyStore.getInstance("AndroidKeyStore");
        ks.load(null);
        if (ks.containsAlias(KEY_ALIAS)) {
            return ((KeyStore.SecretKeyEntry) ks.getEntry(KEY_ALIAS, null)).getSecretKey();
        }
        KeyGenerator kg = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore");
        kg.init(new KeyGenParameterSpec.Builder(
                KEY_ALIAS,
                KeyProperties.PURPOSE_ENCRYPT | KeyProperties.PURPOSE_DECRYPT)
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .setKeySize(256)
                .build());
        return kg.generateKey();
    }

    /** 存整条设备记录：{baseUrl, deviceId, token, name, savedAt}。 */
    static synchronized void save(Context c, JSONObject record) {
        try {
            String json = record.toString();
            if (!useKeystore()) {
                Log.w(TAG, "API<23，设备令牌只能明文存储");
                prefs(c).edit().putString(KEY_BLOB, "plain:" +
                        Base64.encodeToString(json.getBytes(StandardCharsets.UTF_8), Base64.NO_WRAP)).apply();
                return;
            }
            Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
            cipher.init(Cipher.ENCRYPT_MODE, key());
            byte[] iv = cipher.getIV();
            byte[] ct = cipher.doFinal(json.getBytes(StandardCharsets.UTF_8));
            byte[] blob = new byte[2 + iv.length + ct.length];
            blob[0] = VERSION;
            blob[1] = (byte) iv.length;
            System.arraycopy(iv, 0, blob, 2, iv.length);
            System.arraycopy(ct, 0, blob, 2 + iv.length, ct.length);
            prefs(c).edit().putString(KEY_BLOB, Base64.encodeToString(blob, Base64.NO_WRAP)).apply();
        } catch (Exception e) {
            Log.e(TAG, "保存设备令牌失败", e);
        }
    }

    /** 读设备记录；不存在/解密失败返回 null。 */
    static synchronized JSONObject load(Context c) {
        String blobB64 = prefs(c).getString(KEY_BLOB, null);
        if (blobB64 == null || blobB64.isEmpty()) return null;
        try {
            if (blobB64.startsWith("plain:")) {
                String json = new String(Base64.decode(blobB64.substring(6), Base64.NO_WRAP), StandardCharsets.UTF_8);
                return new JSONObject(json);
            }
            byte[] blob = Base64.decode(blobB64, Base64.NO_WRAP);
            if (blob.length < 3 || blob[0] != VERSION) return null;
            int ivLen = blob[1] & 0xff;
            if (blob.length <= 2 + ivLen) return null;
            byte[] iv = new byte[ivLen];
            System.arraycopy(blob, 2, iv, 0, ivLen);
            byte[] ct = new byte[blob.length - 2 - ivLen];
            System.arraycopy(blob, 2 + ivLen, ct, 0, ct.length);
            Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
            cipher.init(Cipher.DECRYPT_MODE, key(), new GCMParameterSpec(128, iv));
            String json = new String(cipher.doFinal(ct), StandardCharsets.UTF_8);
            return new JSONObject(json);
        } catch (Exception e) {
            Log.w(TAG, "读取设备令牌失败（可能换机/清密钥）", e);
            return null;
        }
    }

    /** 清掉令牌与 Keystore 密钥（吊销/401 后调用）。 */
    static synchronized void clear(Context c) {
        prefs(c).edit().remove(KEY_BLOB).apply();
        if (!useKeystore()) return;
        try {
            KeyStore ks = KeyStore.getInstance("AndroidKeyStore");
            ks.load(null);
            if (ks.containsAlias(KEY_ALIAS)) ks.deleteEntry(KEY_ALIAS);
        } catch (Exception e) {
            Log.w(TAG, "删除 Keystore 密钥失败", e);
        }
    }

    static synchronized boolean has(Context c) {
        return prefs(c).contains(KEY_BLOB);
    }
}
