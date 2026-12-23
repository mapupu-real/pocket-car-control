package com.otrong.carcontrol.phone;

import android.content.SharedPreferences;
import android.security.keystore.KeyProperties;

final class BleGatewayConfig {
    private static final String KEY_ENABLED = "mqtt.enabled";
    private static final String KEY_SECRET = "mqtt.secret";
    record Values(boolean enabled, String sharedSecret, boolean highRisk) {}
    private final SharedPreferences prefs;

    BleGatewayConfig(SharedPreferences prefs) {
        this.prefs = prefs;
        // Preserve the existing key alias, AAD, opt-in and risk choice across upgrades.
        prefs.edit().remove("mqtt.host").remove("mqtt.port").remove("mqtt.username")
                .remove("mqtt.password").remove("mqtt.password.enc").remove("mqtt.clientId").remove("mqtt.tls").apply();
    }

    private Values cached;
    private static final String ALIAS = "mqtt.credentials.v1";
    private static javax.crypto.SecretKey key(boolean create) throws java.security.GeneralSecurityException, java.io.IOException {
        java.security.KeyStore ks = java.security.KeyStore.getInstance("AndroidKeyStore"); ks.load(null);
        if (ks.containsAlias(ALIAS)) return (javax.crypto.SecretKey) ks.getKey(ALIAS, null);
        if (!create) throw new java.security.KeyStoreException("Missing key");
        javax.crypto.KeyGenerator gen = javax.crypto.KeyGenerator.getInstance("AES", "AndroidKeyStore");
        gen.init(new android.security.keystore.KeyGenParameterSpec.Builder(ALIAS, KeyProperties.PURPOSE_ENCRYPT | KeyProperties.PURPOSE_DECRYPT)
            .setBlockModes(KeyProperties.BLOCK_MODE_GCM).setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE).setKeySize(256).build()); return gen.generateKey();
    }
    static String seal(javax.crypto.SecretKey key, String field, String value) throws java.security.GeneralSecurityException {
        javax.crypto.Cipher c = javax.crypto.Cipher.getInstance("AES/GCM/NoPadding"); c.init(javax.crypto.Cipher.ENCRYPT_MODE,key);
        c.updateAAD(field.getBytes(java.nio.charset.StandardCharsets.UTF_8));
        return java.util.Base64.getEncoder().encodeToString(c.getIV()) + ":" + java.util.Base64.getEncoder().encodeToString(c.doFinal(value.getBytes(java.nio.charset.StandardCharsets.UTF_8)));
    }
    static String open(javax.crypto.SecretKey key,String field,String blob) throws java.security.GeneralSecurityException {
        String[] parts=blob.split(":",-1); if(parts.length!=2) throw new java.security.GeneralSecurityException();
        javax.crypto.Cipher c=javax.crypto.Cipher.getInstance("AES/GCM/NoPadding"); c.init(javax.crypto.Cipher.DECRYPT_MODE,key,new javax.crypto.spec.GCMParameterSpec(128,java.util.Base64.getDecoder().decode(parts[0])));
        c.updateAAD(field.getBytes(java.nio.charset.StandardCharsets.UTF_8)); return new String(c.doFinal(java.util.Base64.getDecoder().decode(parts[1])),java.nio.charset.StandardCharsets.UTF_8);
    }
    boolean highRiskEnabled() { return prefs.getBoolean("mqtt.highRisk", false); }

    synchronized Values load() {
        if (cached != null) return cached;
        try {
            String secret = prefs.contains(KEY_SECRET+".enc")
                    ? open(key(false), KEY_SECRET, prefs.getString(KEY_SECRET+".enc", ""))
                    : prefs.getString(KEY_SECRET, "");
            Values values = new Values(prefs.getBoolean(KEY_ENABLED, false), secret, highRiskEnabled());
            if (prefs.contains(KEY_SECRET)) save(values);
            return cached = values;
        } catch (Exception e) { return new Values(false, "", highRiskEnabled()); }
    }

    synchronized void save(Values values) {
        try {
            var k = key(true);
            String blob = seal(k, KEY_SECRET, values.sharedSecret());
            if (!values.sharedSecret().equals(open(k, KEY_SECRET, blob))) throw new IllegalStateException();
            if (!prefs.edit().putString(KEY_SECRET+".enc", blob).remove(KEY_SECRET)
                    .putBoolean(KEY_ENABLED, values.enabled()).putBoolean("mqtt.highRisk", values.highRisk()).commit())
                throw new IllegalStateException();
            cached = values;
        } catch (Exception e) { throw new IllegalStateException("密钥保存失败"); }
    }
}
