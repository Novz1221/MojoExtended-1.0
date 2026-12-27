package git.artdeell.mojo.altare;

import android.content.Context;
import android.security.keystore.KeyGenParameterSpec;
import android.security.keystore.KeyProperties;
import android.util.AtomicFile;
import java.io.File;
import java.io.FileOutputStream;
import java.nio.charset.StandardCharsets;
import java.security.KeyStore;
import javax.crypto.Cipher;
import javax.crypto.KeyGenerator;
import javax.crypto.SecretKey;
import javax.crypto.spec.GCMParameterSpec;

/** Shared by the launcher and game processes only when the user opts in. */
final class TokenStore {
    private static final String ALIAS = "mojo.altare.v1";
    private final AtomicFile file;

    TokenStore(Context context) {
        file = new AtomicFile(new File(context.getNoBackupFilesDir(), ALIAS));
    }

    // AndroidKeyStore-backed AES-GCM is only available from API 23.
    // Older devices keep the same private file unencrypted instead of crashing.
    private boolean legacy() { return android.os.Build.VERSION.SDK_INT < 23; }

    private SecretKey key() throws Exception {
        KeyStore store = KeyStore.getInstance("AndroidKeyStore");
        store.load(null);
        if (store.containsAlias(ALIAS)) return (SecretKey) store.getKey(ALIAS, null);
        KeyGenerator generator = KeyGenerator.getInstance("AES", "AndroidKeyStore");
        generator.init(new KeyGenParameterSpec.Builder(ALIAS, KeyProperties.PURPOSE_ENCRYPT | KeyProperties.PURPOSE_DECRYPT)
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM).setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE).build());
        return generator.generateKey();
    }

    void save(String token) throws Exception {
        if (legacy()) {
            FileOutputStream out = file.startWrite();
            try {
                out.write(token.getBytes(StandardCharsets.UTF_8));
                file.finishWrite(out);
            } catch (Exception e) { file.failWrite(out); throw e; }
            return;
        }
        Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
        cipher.init(Cipher.ENCRYPT_MODE, key());
        byte[] encrypted = cipher.doFinal(token.getBytes(StandardCharsets.UTF_8));
        FileOutputStream out = file.startWrite();
        try {
            out.write(cipher.getIV());
            out.write(encrypted);
            file.finishWrite(out);
        } catch (Exception e) { file.failWrite(out); throw e; }
    }

    String load() throws Exception {
        if (!file.getBaseFile().exists()) return null;
        byte[] data = file.readFully();
        if (legacy()) return new String(data, StandardCharsets.UTF_8);
        Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
        cipher.init(Cipher.DECRYPT_MODE, key(), new GCMParameterSpec(128, data, 0, 12));
        return new String(cipher.doFinal(data, 12, data.length - 12), StandardCharsets.UTF_8);
    }

    void forget() { file.delete(); }
}
