package com.otrong.carcontrol.phone;

import android.content.SharedPreferences;
import android.security.keystore.KeyProperties;

/** Persists the MQTT gateway connection settings shown on the phone Settings screen. */
final class MqttGatewayConfig {
    private static final String KEY_ENABLED = "mqtt.enabled";
    private static final String KEY_HOST = "mqtt.host";
    private static final String KEY_PORT = "mqtt.port";
    private static final String KEY_USERNAME = "mqtt.username";
    private static final String KEY_PASSWORD = "mqtt.password";
    private static final String KEY_SECRET = "mqtt.secret";
    private static final String KEY_CLIENT_ID = "mqtt.clientId";

    record Values(boolean enabled, String host, int port, String username, String password, String sharedSecret, boolean highRisk, boolean tls) {
        Values { host = clean(host); username = clean(username); password = clean(password); sharedSecret = clean(sharedSecret); }
        private static String clean(String s) { return s == null ? "" : s.trim(); }
        Values withEnabled(boolean value) {
            return new Values(value, host, port, username, password, sharedSecret, highRisk, tls);
        }

        String brokerUri() {
            return (tls ? "ssl://" : "tcp://") + host + ":" + port;
        }

        boolean validHost() {
            try {
                java.net.URI uri = java.net.URI.create(brokerUri());
                return host.equals(uri.getHost()) && uri.getPort() == port;
            } catch (IllegalArgumentException invalid) {
                return false;
            }
        }

        boolean complete() {
            return validHost()
                    && port >= 1 && port <= 65535
                    && username != null && !username.trim().isEmpty()
                    && password != null && !password.isEmpty()
                    && sharedSecret != null && !sharedSecret.isEmpty();
        }
    }

    private final SharedPreferences prefs;

    MqttGatewayConfig(SharedPreferences prefs) {
        this.prefs = prefs;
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
        String password="", secret="";
        boolean legacy=prefs.contains(KEY_PASSWORD)||prefs.contains(KEY_SECRET);
        boolean sealed=prefs.contains(KEY_PASSWORD+".enc")||prefs.contains(KEY_SECRET+".enc");
        try {
            if(sealed){ var k=key(false); password=open(k,KEY_PASSWORD,prefs.getString(KEY_PASSWORD+".enc","")); secret=open(k,KEY_SECRET,prefs.getString(KEY_SECRET+".enc","")); }
            else if(legacy){ password=prefs.getString(KEY_PASSWORD,""); secret=prefs.getString(KEY_SECRET,""); }
            Values result = new Values(
                prefs.getBoolean(KEY_ENABLED, false),
                prefs.getString(KEY_HOST, ""),
                prefs.getInt(KEY_PORT, 1883),
                prefs.getString(KEY_USERNAME, ""),
                password, secret, highRiskEnabled(), prefs.getBoolean("mqtt.tls", false));
            if(legacy) save(result); else cached=result;
            return result;
        } catch(Exception failed){ return new Values(false,"",1883,"","","",false,false); }
    }

    synchronized void save(Values values) {
        try { var k=key(true);
            String pw=seal(k,KEY_PASSWORD,values.password()), sec=seal(k,KEY_SECRET,values.sharedSecret());
            if(!values.password().equals(open(k,KEY_PASSWORD,pw)) || !values.sharedSecret().equals(open(k,KEY_SECRET,sec))) throw new IllegalStateException();
            boolean saved=prefs.edit()
                .putBoolean("mqtt.highRisk", values.highRisk())
                .putBoolean("mqtt.tls", values.tls())
                .putBoolean(KEY_ENABLED, values.enabled())
                .putString(KEY_HOST, values.host() == null ? "" : values.host().trim())
                .putInt(KEY_PORT, values.port())
                .putString(KEY_USERNAME, values.username() == null ? "" : values.username().trim())
                .putString(KEY_PASSWORD+".enc",pw).putString(KEY_SECRET+".enc",sec)
                .remove(KEY_PASSWORD).remove(KEY_SECRET).commit();
            if(!saved) throw new IllegalStateException(); cached=values;
        } catch(Exception failed){cached=null; throw new IllegalStateException("凭据加密保存失败");}
    }

    /** Returns an empty string when the values may be saved, otherwise a user-facing reason. */
    static String validate(Values values) {
        if (values.port() < 1 || values.port() > 65535) return "端口必须在 1–65535 之间";
        if (!values.host().isEmpty() && !values.validHost()) return "请只填写域名或 IP 地址";
        if (!values.enabled()) return "";
        if (values.host() == null || values.host().trim().isEmpty()) return "请填写 NAS 地址";
        if (!values.complete()) {
            if (values.username() == null || values.username().trim().isEmpty()) return "请填写 MQTT 用户名";
            if (values.password() == null || values.password().isEmpty()) return "请填写 MQTT 密码";
            if (values.sharedSecret() == null || values.sharedSecret().isEmpty()) return "请填写共享密钥";
        }
        return "";
    }

    String clientId() {
        String existing = prefs.getString(KEY_CLIENT_ID, "");
        if (!existing.isEmpty()) return existing;
        String generated = "pocket_galaxy_" + java.util.UUID.randomUUID().toString().replace("-", "").substring(0, 12);
        prefs.edit().putString(KEY_CLIENT_ID, generated).apply();
        return generated;
    }
}
