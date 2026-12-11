package git.artdeell.mojo.utils;

import android.content.Context;
import android.util.Log;
import android.widget.Toast;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

import java.io.File;
import java.io.FileInputStream;
import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicBoolean;

import com.kdt.mcgui.ProgressLayout;

import git.artdeell.mojo.Architecture;
import git.artdeell.mojo.BuildConfig;
import git.artdeell.mojo.MojoApplication;
import git.artdeell.mojo.R;
import git.artdeell.mojo.prefs.LauncherPreferences;
import git.artdeell.mojo.Tools;

/**
 * Pustaka shader Vulkan (shaderc dan spvc/SPIRV-Cross) tidak dibundel di APK supaya ukuran aplikasi kecil.
 * File-nya diunduh dari folder {@code shaderc/<abi>/} dan {@code spvc/<abi>/} di repo (lewat GitHub API,
 * jadi nama file tidak perlu ditulis di kode), disimpan di folder data aplikasi, lalu folder itu
 * ditambahkan ke LD_LIBRARY_PATH saat game dijalankan.
 */
public final class VulkanShaderLibs {
    private static final String[] REPO_FOLDERS = {"shaderc", "spvc"};
    private static final String MARKER = ".complete";
    private static final long MIN_VALID_SIZE = 10 * 1024;

    private VulkanShaderLibs() {}

    public static String abiFolder() {
        int arch = Architecture.getDeviceArchitecture();
        if (arch == Architecture.ARCH_ARM64) return "arm64-v8a";
        if (arch == Architecture.ARCH_ARM) return "armeabi-v7a";
        return null;
    }

    /** Folder tujuan di penyimpanan aplikasi. */
    public static File getDir() {
        String abi = abiFolder();
        return new File(Tools.DIR_DATA, "vk_shader_libs/" + (abi == null ? "unsupported" : abi));
    }

    /** True kalau semua pustaka sudah diunduh dan lengkap. */
    public static boolean isDownloaded() {
        File dir = getDir();
        if (!new File(dir, MARKER).isFile()) return false;
        File[] files = dir.listFiles((d, name) -> name.endsWith(".so"));
        if (files == null || files.length == 0) return false;
        for (File f : files) if (!isValid(f)) return false;
        return true;
    }

    /** Unduh semua pustaka. Dipanggil dari thread background. */
    public static synchronized void download(Tools.DownloaderFeedback feedback) throws IOException {
        if (isDownloaded()) return; // sudah diunduh oleh pemanggil lain
        String abi = abiFolder();
        if (abi == null) throw new IOException("Arsitektur perangkat tidak didukung");

        // 1) kumpulkan daftar file dari folder repo
        List<String[]> items = new ArrayList<>(); // {nama, url}
        for (String folder : REPO_FOLDERS) {
            String api = "https://api.github.com/repos/" + BuildConfig.REPO_SLUG + "/contents/"
                    + folder + "/" + abi + "?ref=" + BuildConfig.REPO_BRANCH;
            JsonArray listing;
            try {
                JsonElement root = JsonParser.parseString(DownloadUtils.downloadString(api));
                listing = root.getAsJsonArray();
            } catch (IOException e) {
                throw e;
            } catch (Exception e) {
                throw new IOException("Daftar file " + folder + "/" + abi + " tidak bisa dibaca", e);
            }
            int before = items.size();
            for (JsonElement el : listing) {
                JsonObject o = el.getAsJsonObject();
                String name = o.get("name").getAsString();
                if ("file".equals(o.get("type").getAsString()) && name.endsWith(".so") && !o.get("download_url").isJsonNull()) {
                    items.add(new String[]{name, o.get("download_url").getAsString()});
                }
            }
            if (items.size() == before) throw new IOException("Folder " + folder + "/" + abi + " di repo tidak berisi file .so");
        }

        // 2) unduh ke folder sementara, lalu ganti folder tujuan
        File dir = getDir();
        File tmpDir = new File(dir.getParentFile(), dir.getName() + ".tmp");
        deleteRecursive(tmpDir);
        if (!tmpDir.mkdirs()) throw new IOException("Tidak bisa membuat folder sementara");
        try {
            for (int i = 0; i < items.size(); i++) {
                final int index = i;
                File out = new File(tmpDir, items.get(i)[0]);
                DownloadUtils.downloadFileMonitored(items.get(i)[1], out, new byte[65535],
                        (curr, max) -> feedback.updateProgress(index * 100 + (max > 0 ? (int) (100L * curr / max) : 0), items.size() * 100));
                if (!isValid(out)) throw new IOException("File " + out.getName() + " yang diunduh tidak valid");
            }
            if (!new File(tmpDir, MARKER).createNewFile()) throw new IOException("Tidak bisa menandai unduhan selesai");
            deleteRecursive(dir);
            if (!tmpDir.renameTo(dir)) throw new IOException("Tidak bisa menyimpan pustaka");
        } finally {
            deleteRecursive(tmpDir);
        }
    }

    private static final String PREF_OPT_OUT = "vkShaderLibsOptOut";
    private static final AtomicBoolean AUTO_RUNNING = new AtomicBoolean();

    /** Dicatat saat pengguna mematikan tombolnya, supaya tidak diunduh ulang otomatis. */
    public static void setOptOut(boolean optOut) {
        LauncherPreferences.DEFAULT_PREF.edit().putBoolean(PREF_OPT_OUT, optOut).apply();
    }

    /** Unduh di latar belakang saat launcher dibuka, kalau belum ada. Gagal = dicoba lagi lain kali. */
    public static void autoDownload(Context context) {
        if (abiFolder() == null || isDownloaded()
                || LauncherPreferences.DEFAULT_PREF.getBoolean(PREF_OPT_OUT, false)
                || !AUTO_RUNNING.compareAndSet(false, true)) return;
        Context app = context.getApplicationContext();
        ProgressLayout.setProgress(ProgressLayout.VULKAN_LIBS, 0, R.string.vkshaderlibs_download_message);
        MojoApplication.sExecutorService.execute(() -> {
            try {
                int[] last = {-1};
                download((curr, max) -> {
                    int percent = max > 0 ? (int) (100L * curr / max) : 0;
                    if (percent == last[0]) return;
                    last[0] = percent;
                    ProgressLayout.setProgress(ProgressLayout.VULKAN_LIBS, percent, R.string.vkshaderlibs_download_message);
                });
            } catch (IOException | RuntimeException e) {
                Log.w("VulkanShaderLibs", "Unduhan otomatis gagal", e);
                Tools.runOnUiThread(() -> Toast.makeText(app, R.string.vkshaderlibs_auto_failed, Toast.LENGTH_LONG).show());
            } finally {
                ProgressLayout.clearProgress(ProgressLayout.VULKAN_LIBS);
                AUTO_RUNNING.set(false);
            }
        });
    }

    public static void delete() {
        deleteRecursive(getDir());
    }

    private static boolean isValid(File f) {
        if (!f.isFile() || f.length() < MIN_VALID_SIZE) return false;
        try (FileInputStream in = new FileInputStream(f)) {
            byte[] m = new byte[4];
            return in.read(m) == 4 && m[0] == 0x7f && m[1] == 'E' && m[2] == 'L' && m[3] == 'F';
        } catch (IOException e) {
            return false;
        }
    }

    private static void deleteRecursive(File f) {
        if (f == null || !f.exists()) return;
        File[] children = f.listFiles();
        if (children != null) for (File c : children) deleteRecursive(c);
        //noinspection ResultOfMethodCallIgnored
        f.delete();
    }
}
