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

    private static native void setPacing(int fps, float refreshRate);

    public static boolean configurePacing(int fps, float refreshRate) {
        if (!available) return false;
        try {
            setPacing(fps, refreshRate);
            return true;
        } catch (UnsatisfiedLinkError olderLibrary) {
            return false;
        }
    }

    private static native byte[] catalog(int op, byte[] data);
    private static native float[] motion(int kind, float factor);
    public static native boolean touchBatch(java.nio.ByteBuffer bounds, int count,
                                            java.nio.ByteBuffer points, int fingers);
    public static native int gyroStep(java.nio.ByteBuffer state, float x, float y, float z, float w,
                                      float sensitivity, boolean smooth, boolean warmup);
    private static native int transfer(byte[] paths, long size, Object transport);

    public static int download(File part, File target, long size, String sha, Object transport) {
        if (!available) return 1;
        String paths = part.getAbsolutePath() + '\0' + target.getAbsolutePath() + '\0' + (sha == null ? "" : sha);
        try {
            return transfer(paths.getBytes(StandardCharsets.UTF_8), size, transport);
        } catch (UnsatisfiedLinkError ignored) {
            return 1;
        }
    }

    private static byte[] query(int op, String input) {
        if (!available) return null;
        try {
            return catalog(op, input.getBytes(StandardCharsets.UTF_8));
        } catch (UnsatisfiedLinkError ignored) {
            return null;
        }
    }

    private static String[] records(int op, String input) {
        byte[] data = query(op, input);
        if (data == null) return null;
        return data.length == 0 ? new String[0] : new String(data, StandardCharsets.UTF_8).split("\0");
    }

    public static String[] listMods(File dir) {
        return records(0, dir.getAbsolutePath());
    }

    public static Boolean hasMod(File dir, String base) {
        if (!available) return null;
        byte[] result = query(3, dir.getAbsolutePath() + '\0' + base);
        if (result == null || result.length != 1) return null;
        return result[0] != 0;
    }

    public static boolean toggleMod(File file) throws java.io.IOException {
        byte[] status = query(1, file.getAbsolutePath());
        if (status == null) return false;
        if (status[0] == 1) throw new java.io.IOException("Sudah ada file bernama sama: " + file.getName());
        if (status[0] != 0) throw new java.io.IOException("Gagal mengubah " + file.getName());
        return true;
    }

    public static String[] pendingAssets(String index) {
        return records(2, index);
    }

    /** Hasil validasi aset oleh Rust. `fallback` berarti pemanggil memakai jalur Java lama. */
    public static final class PendingAssets {
        public final boolean ok;
        public final boolean fallback;
        public final String error;
        public final String[] records;

        private PendingAssets(boolean ok, boolean fallback, String error, String[] records) {
            this.ok = ok;
            this.fallback = fallback;
            this.error = error;
            this.records = records;
        }
    }

    public static PendingAssets pendingAssetsChecked(String index) {
        byte[] data = query(4, index);
        if (data == null || data.length == 0) return new PendingAssets(false, true, null, null);
        if (data[0] == '2') return new PendingAssets(false, true, null, null);
        if (data[0] == '1') {
            String error = new String(data, 1, data.length - 1, StandardCharsets.UTF_8);
            return new PendingAssets(false, false, error, null);
        }
        String[] records = data.length == 1 ? new String[0]
                : new String(data, 1, data.length - 1, StandardCharsets.UTF_8).split("\0");
        return new PendingAssets(true, false, null, records);
    }

    /** Parsing + validasi indeks aset langsung dari file JSON. */
    public static String[] pendingAssetsFromIndex(File index, String name, String assetsPath,
                                                  String obsoletePath, String mode) {
        String input = index.getAbsolutePath() + '\0' + name + '\0' + assetsPath + '\0'
                + obsoletePath + '\0' + mode;
        return records(7, input);
    }

    /** `provider\0module\0version\0extra\0path\0`, path kosong kalau versi null. */
    public static String[] mavenFromName(String name, String suffix, String extension) {
        return records(5, "p\0" + name + '\0' + (suffix == null ? "" : suffix) + '\0'
                + (extension == null ? ".jar" : extension));
    }

    public static String[] mavenFromParts(String provider, String module, String version, String extra,
                                          String suffix, String extension) {
        return records(5, "f\0" + provider + '\0' + module + '\0' + (version == null ? "" : version) + '\0'
                + (extra == null ? "" : extra) + '\0' + (suffix == null ? "" : suffix) + '\0'
                + (extension == null ? ".jar" : extension));
    }

    /** `title\0description\0iconPath\0`. Null kalau Rust tidak menangani formatnya. */
    public static String[] contentMeta(File file, int kind, String name) {
        return records(6, kind + "\0" + file.getAbsolutePath() + '\0' + name);
    }

    /** `release\0snapshot\0(id\0type\0time\0releaseTime\0sha1\0url\0size\0)*END`. */
    public static String[] versionList(String json) {
        return records(8, json);
    }

    /** Versi individual + inheritsFrom sudah digabung Rust; hasilnya JSON kanonik. */
    public static String versionFile(String path, boolean skipInheriting) {
        byte[] data = query(9, path + '\0' + (skipInheriting ? '1' : '0'));
        return data == null ? null : new String(data, StandardCharsets.UTF_8);
    }

    static float[] motionSamples(int kind, float factor) {
        if (!available) return null;
        try {
            return motion(kind, factor);
        } catch (UnsatisfiedLinkError ignored) {
            return null;
        }
    }

    private static native byte[] hashFile(byte[] path, boolean sha256);
    private static native String longHash(byte[] input);
    private static native int verifySha1(byte[] path, byte[] expected);
    private static native byte[] parseLrc(byte[] utf8);
    private static native int skinSlim(byte[] png);
    private static native byte[] zipExtract(byte[] zip, byte[] prefix, byte[] dest);
    private static native int lyricIndex(long[] times, long pos, long slack);
    static native long uiStart(android.view.Surface surface, int mode, int argb);
    static native void uiSetLevel(long handle, int level);
    static native void uiSetVisible(long handle, boolean visible);
    static native void uiStop(long handle);
    static native void uiSetStyle(long handle, int track, int thumb, boolean pressed);
    private static native int[] renderCircle(int size, int argb);

    /** Piksel ARGB (tidak premultiplied) lingkaran size x size, atau null kalau Rust tidak tersedia. */
    public static int[] circlePixels(int size, int argb) {
        if (!available || size <= 0) return null;
        try {
            return renderCircle(size, argb);
        } catch (Throwable t) {
            return null;
        }
    }

    /** Indeks baris lirik aktif (times terurut naik). -2 = Rust tidak tersedia, pakai jalur Java. */
    public static int lyricIndexOf(long[] times, long pos, long slack) {
        if (!available) return -2;
        try {
            return lyricIndex(times, pos, slack);
        } catch (Throwable t) {
            return -2;
        }
    }

    /**
     * Ekstrak entri zip berawalan `prefix` ke `dest` memakai Rust (paralel, cek CRC, menolak path berbahaya).
     * true = selesai. false = Rust tidak tersedia / format tidak didukung, pakai jalur Java.
     * Melempar IOException kalau arsip rusak atau berisi path berbahaya.
     */
    public static boolean zipExtract(File zip, String prefix, File dest) throws java.io.IOException {
        if (!available) return false;
        byte[] r;
        try {
            r = zipExtract(zip.getAbsolutePath().getBytes(StandardCharsets.UTF_8),
                    prefix.getBytes(StandardCharsets.UTF_8),
                    dest.getAbsolutePath().getBytes(StandardCharsets.UTF_8));
        } catch (Throwable t) {
            return false;
        }
        if (r == null || r.length < 1) return false;
        if (r[0] == 0) return true;
        if (r[0] == 1) return false;
        throw new java.io.IOException(new String(r, 1, r.length - 1, StandardCharsets.UTF_8));
    }

    static String downloadKey(byte[] input) {
        if (!available) return null;
        try {
            return longHash(input);
        } catch (UnsatisfiedLinkError ignored) {
            return null;
        }
    }

    /** 1 = cocok, 0 = berbeda, -1 = gunakan pemeriksaan Java. */
    static int checkDownload(File file, String expected) {
        if (!available || expected.length() != 40) return -1;
        try {
            return verifySha1(file.getAbsolutePath().getBytes(StandardCharsets.UTF_8),
                    expected.getBytes(StandardCharsets.UTF_8));
        } catch (UnsatisfiedLinkError ignored) {
            return -1;
        }
    }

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
