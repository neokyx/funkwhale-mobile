package io.github.neokyx.funkwhalemobile;

import android.content.Context;
import android.content.SharedPreferences;
import android.security.keystore.KeyGenParameterSpec;
import android.security.keystore.KeyProperties;
import android.util.Base64;

import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.KeyStore;

import javax.crypto.Cipher;
import javax.crypto.KeyGenerator;
import javax.crypto.SecretKey;
import javax.crypto.spec.GCMParameterSpec;

/** Garde le jeton chiffré par une clé AES qui ne quitte pas le Keystore du téléphone. */
final class KeyVault implements FunkwhaleApi.Store {

    private static final String KEYSTORE = "AndroidKeyStore";
    private static final String ALIAS = "funkwhale-session";
    private static final String CIPHER = "AES/GCM/NoPadding";

    private final SharedPreferences prefs;
    /** Jeton déjà déchiffré : chaque pochette en a besoin, et le Keystore est lent. */
    private String known;

    KeyVault(Context context) {
        prefs = context.getSharedPreferences("session", Context.MODE_PRIVATE);
    }

    @Override
    public synchronized String baseUrl() {
        return prefs.getString("base", null);
    }

    @Override
    public synchronized String apiRoot() {
        return prefs.getString("api", FunkwhaleApi.V1);
    }

    @Override
    public synchronized String user() {
        return prefs.getString("user", null);
    }

    @Override
    public synchronized boolean guest() {
        return prefs.getBoolean("guest", false);
    }

    @Override
    public synchronized String token() {
        if (known != null) return known;
        String iv = prefs.getString("iv", null);
        String sealed = prefs.getString("token", null);
        if (iv == null || sealed == null) return null;
        try {
            Cipher cipher = Cipher.getInstance(CIPHER);
            cipher.init(Cipher.DECRYPT_MODE, secret(),
                    new GCMParameterSpec(128, Base64.decode(iv, Base64.NO_WRAP)));
            known = new String(cipher.doFinal(Base64.decode(sealed, Base64.NO_WRAP)), StandardCharsets.UTF_8);
            return known;
        } catch (Exception e) {
            // Keystore réinitialisé (restauration, changement de verrouillage…) : il faudra se reconnecter.
            prefs.edit().remove("iv").remove("token").apply();
            return null;
        }
    }

    @Override
    public synchronized void save(String baseUrl, String apiRoot, String token, String user)
            throws FunkwhaleApi.Failure {
        SharedPreferences.Editor edit = prefs.edit().putString("base", baseUrl).putString("api", apiRoot)
                .putString("user", user).putBoolean("guest", token == null).remove("iv").remove("token");
        if (token != null) {
            try {
                Cipher cipher = Cipher.getInstance(CIPHER);
                cipher.init(Cipher.ENCRYPT_MODE, secret());
                byte[] sealed = cipher.doFinal(token.getBytes(StandardCharsets.UTF_8));
                edit.putString("iv", Base64.encodeToString(cipher.getIV(), Base64.NO_WRAP))
                        .putString("token", Base64.encodeToString(sealed, Base64.NO_WRAP));
            } catch (Exception e) {
                throw new FunkwhaleApi.Failure("vault", String.valueOf(e.getMessage()));
            }
        }
        edit.apply();
        known = token;
    }

    @Override
    public synchronized void setApiRoot(String apiRoot) {
        prefs.edit().putString("api", apiRoot).apply();
    }

    /** Oublie le jeton et le compte, mais garde l'adresse du serveur pour préremplir la reconnexion. */
    @Override
    public synchronized void clear() {
        known = null;
        prefs.edit().remove("iv").remove("token").remove("user").remove("guest").apply();
    }

    private static SecretKey secret() throws GeneralSecurityException, java.io.IOException {
        KeyStore store = KeyStore.getInstance(KEYSTORE);
        store.load(null);
        KeyStore.Entry entry = store.getEntry(ALIAS, null);
        if (entry instanceof KeyStore.SecretKeyEntry) return ((KeyStore.SecretKeyEntry) entry).getSecretKey();

        KeyGenerator generator = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, KEYSTORE);
        generator.init(new KeyGenParameterSpec.Builder(ALIAS,
                KeyProperties.PURPOSE_ENCRYPT | KeyProperties.PURPOSE_DECRYPT)
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .setKeySize(256)
                .build());
        return generator.generateKey();
    }
}
