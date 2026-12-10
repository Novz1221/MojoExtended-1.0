package git.artdeell.mojo.utils;

import androidx.annotation.NonNull;

import java.io.File;
import java.io.FileInputStream;
import java.io.IOException;

import git.artdeell.mojo.Architecture;
import git.artdeell.mojo.BuildConfig;
import git.artdeell.mojo.Tools;

/**
 * SFPEW (SimpleFPEWrapper) tidak dibundel di dalam APK supaya ukuran aplikasi kecil.
 * Library-nya diunduh sekali saja saat pengguna menyalakan tombol SFPEW, lalu disimpan di folder data aplikasi.
 * Sumber unduhan: {@link BuildConfig#SFPEW_BASE_URL} + "/&lt;arsitektur&gt;/libSimpleFPEWrapper.so"
 */
public final class SfpewLibrary {
    public static final String LIBRARY_NAME = "libSimpleFPEWrapper.so";
    private static final long MIN_VALID_SIZE = 100 * 1024;

    private SfpewLibrary() {}

    /** Nama folder arsitektur di repo (sama dengan nama ABI Android), atau null kalau arsitektur tidak didukung. */
    public static String abiFolder() {
        int arch = Architecture.getDeviceArchitecture();
        if (arch == Architecture.ARCH_ARM64) return "arm64-v8a";
        if (arch == Architecture.ARCH_ARM) return "armeabi-v7a";
        return null;
    }

    /** Lokasi file library di penyimpanan aplikasi (belum tentu sudah ada). */
    public static File getFile() {
        String abi = abiFolder();
        return new File(Tools.DIR_DATA, "sfpew/" + (abi == null ? "unsupported" : abi) + "/" + LIBRARY_NAME);
    }

    public static boolean isDownloaded() {
        return isValid(getFile());
    }

    public static String getDownloadUrl() {
        String abi = abiFolder();
        if (abi == null) return null;
        String base = BuildConfig.SFPEW_BASE_URL;
        if (base.endsWith("/")) base = base.substring(0, base.length() - 1);
        return base + "/" + abi + "/" + LIBRARY_NAME;
    }

    /** Unduh library kalau belum ada. Dipanggil dari thread background. */
    public static void ensureDownloaded(Tools.DownloaderFeedback feedback) throws IOException {
        if (isDownloaded()) return;
        String url = getDownloadUrl();
        if (url == null) throw new IOException("Arsitektur perangkat tidak didukung oleh SFPEW");

        File target = getFile();
        File temp = new File(target.getParentFile(), LIBRARY_NAME + ".tmp");
        try {
            DownloadUtils.downloadFileMonitored(url, temp, new byte[65535], feedback);
            if (!isValid(temp)) throw new IOException("File SFPEW yang diunduh tidak valid");
            if (target.exists() && !target.delete()) throw new IOException("Tidak bisa mengganti file SFPEW lama");
            if (!temp.renameTo(target)) throw new IOException("Tidak bisa menyimpan file SFPEW");
        } finally {
            if (temp.exists()) //noinspection ResultOfMethodCallIgnored
                temp.delete();
        }
    }

    public static void delete() {
        File f = getFile();
        if (f.exists()) //noinspection ResultOfMethodCallIgnored
            f.delete();
    }

    /** File dianggap valid kalau cukup besar dan berawalan tanda ELF (bukan halaman error HTML). */
    private static boolean isValid(@NonNull File f) {
        if (!f.isFile() || f.length() < MIN_VALID_SIZE) return false;
        try (FileInputStream in = new FileInputStream(f)) {
            byte[] magic = new byte[4];
            return in.read(magic) == 4 && magic[0] == 0x7f && magic[1] == 'E' && magic[2] == 'L' && magic[3] == 'F';
        } catch (IOException e) {
            return false;
        }
    }
}
