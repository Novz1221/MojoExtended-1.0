package git.artdeell.mojo.utils;

import android.content.Context;
import android.util.Log;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

import git.artdeell.mojo.Architecture;
import git.artdeell.mojo.BuildConfig;
import git.artdeell.mojo.MojoApplication;
import git.artdeell.mojo.Tools;

import java.io.BufferedInputStream;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;

/**
 * Renderer native libraries (LTW / Mesa) yang tidak dibundel di APK.
 * File .so diunduh dari folder renderer_libs/<nama>/<abi>/ di repo (sama seperti shaderc/spvc),
 * disimpan di filesDir/renderer-libs/<abi>/, lalu ditambahkan ke java.library.path dan
 * JREUtils.setLibraryOverrides() saat game dijalankan.
 */
public final class RendererLibs {
    private static final String TAG = "RendererLibs";
    private static final String[] FOLDERS = {"ltw", "mesa"};
    private static final String MARKER = ".complete";

    private static volatile boolean done;
    private static volatile boolean failed;

    private RendererLibs() {}

    public static void ensureAsync(Context ctx) {
        MojoApplication.sExecutorService.execute(() -> {
            try {
                ensure(ctx);
            } catch (Throwable t) {
                Log.w(TAG, "Renderer libs download: " + t);
            }
        });
    }

    public static synchronized void ensure(Context ctx) throws IOException {
        if (done) return;
        done = true; // satu percobaan per proses; cache lokal dipakai kalau gagal

        String abi = abi();
        if (abi == null) {
            failed = true;
            return;
        }

        File dir = dir(ctx);
        if (new File(dir, MARKER).isFile()) return;

        File tmp = new File(dir.getParentFile(), dir.getName() + ".tmp");
        deleteRecursive(tmp);
        if (!tmp.mkdirs()) throw new IOException("gagal membuat folder sementara");

        int count = 0;
        try {
            for (String folder : FOLDERS) {
                // Mesa bisa dibundel lewat renderer_libs/mesa/<abi> → jniLibs; kalau sudah ada,
                // tidak perlu diunduh lagi dari repo.
                if ("mesa".equals(folder)
                        && new File(Tools.NATIVE_LIB_DIR, "libEGL_mesa.so").exists()) continue;
                String api = "https://api.github.com/repos/" + BuildConfig.REPO_SLUG
                        + "/contents/renderer_libs/" + folder + "/" + abi
                        + "?ref=" + BuildConfig.REPO_BRANCH;
                JsonArray listing;
                try {
                    JsonElement root = JsonParser.parseString(downloadString(api));
                    listing = root.getAsJsonArray();
                } catch (Exception e) {
                    Log.w(TAG, "Folder renderer_libs/" + folder + "/" + abi + " tidak tersedia: " + e);
                    continue; // Mesa belum ada → LTW tetap dipakai
                }
                for (JsonElement el : listing) {
                    JsonObject o = el.getAsJsonObject();
                    String name = o.get("name").getAsString();
                    if (!"file".equals(o.get("type").getAsString()) || !name.endsWith(".so")) continue;
                    if (o.get("download_url").isJsonNull()) continue;
                    File out = new File(tmp, name);
                    downloadToFile(o.get("download_url").getAsString(), out);
                    if (out.length() < 10 * 1024) throw new IOException("File " + name + " tidak valid");
                    count++;
                    Log.i(TAG, "Downloaded " + folder + "/" + name);
                }
            }
            if (count == 0) {
                failed = true;
                return;
            }
            if (!new File(tmp, MARKER).createNewFile()) throw new IOException("gagal menandai unduhan");
            deleteRecursive(dir);
            if (!tmp.renameTo(dir)) throw new IOException("gagal menyimpan renderer libs");
        } finally {
            deleteRecursive(tmp);
        }
    }

    private static String abi() {
        switch (Tools.DEVICE_ARCHITECTURE) {
            case Architecture.ARCH_ARM64: return "arm64-v8a";
            case Architecture.ARCH_ARM: return "armeabi-v7a";
            default: return null;
        }
    }

    public static File dir(Context ctx) {
        return new File(ctx.getFilesDir(), "renderer-libs/" + abi());
    }

    public static boolean exists(Context ctx, String name) {
        if (name == null) return false;
        return new File(dir(ctx), name).isFile()
                || new File(Tools.NATIVE_LIB_DIR, name).exists();
    }

    /** Nama .so hasil unduhan, untuk JREUtils.setLibraryOverrides(). */
    public static String[] overrides(Context ctx) {
        File d = dir(ctx);
        String[] names = d.isDirectory() ? d.list((f, s) -> s.endsWith(".so")) : null;
        return names != null ? names : new String[0];
    }

    private static String downloadString(String url) throws IOException {
        HttpURLConnection conn = (HttpURLConnection) new URL(url).openConnection();
        conn.setConnectTimeout(15_000);
        conn.setReadTimeout(30_000);
        conn.setInstanceFollowRedirects(true);
        try (InputStream in = new BufferedInputStream(conn.getInputStream());
             ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            byte[] buf = new byte[16384];
            int n;
            while ((n = in.read(buf)) > 0) out.write(buf, 0, n);
            return new String(out.toByteArray(), StandardCharsets.UTF_8);
        } finally {
            conn.disconnect();
        }
    }

    private static void downloadToFile(String url, File target) throws IOException {
        HttpURLConnection conn = (HttpURLConnection) new URL(url).openConnection();
        conn.setConnectTimeout(15_000);
        conn.setReadTimeout(60_000);
        conn.setInstanceFollowRedirects(true);
        try (InputStream in = new BufferedInputStream(conn.getInputStream());
             FileOutputStream out = new FileOutputStream(target)) {
            byte[] buf = new byte[16384];
            int n;
            while ((n = in.read(buf)) > 0) out.write(buf, 0, n);
        } finally {
            conn.disconnect();
        }
    }

    private static void deleteRecursive(File f) {
        File[] children = f.listFiles();
        if (children != null) {
            for (File c : children) deleteRecursive(c);
        }
        f.delete();
    }

    public static boolean failed() {
        return failed;
    }
}
