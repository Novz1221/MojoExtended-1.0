package git.artdeell.mojo.utils;

import java.io.File;
import java.nio.charset.StandardCharsets;

/**
 * Jembatan ke pustaka native Rust "mojocore". Kalau pustaka tidak ada (build tanpa Rust),
 * {@link #available} bernilai false dan pemanggil memakai implementasi Java.
 */
public final class RustCore {
    public static final boolean available;

    static {
        boolean ok;
        try {
            System.loadLibrary("mojocore");
            ok = true;
        } catch (Throwable t) {
            ok = false;
        }
        available = ok;
    }

    private RustCore() {}

    private static native byte[] hashFile(byte[] path, boolean sha256);
    private static native byte[] parseLrc(byte[] utf8);
    private static native int skinSlim(byte[] png);

    /** SHA-1 file, atau null kalau Rust tidak tersedia / gagal baca. */
    public static byte[] sha1(File f) {
        return hash(f, false);
    }

    public static byte[] sha256(File f) {
        return hash(f, true);
    }

    private static byte[] hash(File f, boolean sha256) {
        if (!available) return null;
        try {
            return hashFile(f.getAbsolutePath().getBytes(StandardCharsets.UTF_8), sha256);
        } catch (Throwable t) {
            return null;
        }
    }

    /** Hasil berformat "ms\tteks\n" per baris, atau null. */
    public static String parseLrc(String lrc) {
        if (!available) return null;
        try {
            byte[] r = parseLrc(lrc.getBytes(StandardCharsets.UTF_8));
            return r == null ? null : new String(r, StandardCharsets.UTF_8);
        } catch (Throwable t) {
            return null;
        }
    }

    /** 1 = slim, 0 = klasik, -1 = tidak diketahui (pakai cara lain). */
    public static int skinSlim(byte[] png, boolean unused) {
        if (!available) return -1;
        try {
            return skinSlim(png);
        } catch (Throwable t) {
            return -1;
        }
    }
}
