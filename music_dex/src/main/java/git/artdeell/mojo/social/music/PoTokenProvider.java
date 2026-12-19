package git.artdeell.mojo.social.music;

import android.content.Context;

import java.io.IOException;

/**
 * Stub untuk kompilasi dex musik. Saat runtime classloader induk (APK) yang dipakai,
 * sehingga implementasi asli di app_mojo yang kembali dipakai.
 */
public final class PoTokenProvider {
    private PoTokenProvider() {}

    public static String mint(Context ctx, String identifier) throws IOException {
        throw new IOException("PoTokenProvider stub");
    }
}
