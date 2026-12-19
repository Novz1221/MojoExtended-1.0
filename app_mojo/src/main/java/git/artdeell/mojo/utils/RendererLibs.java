package git.artdeell.mojo.utils;

import android.content.Context;
import android.util.Log;

import git.artdeell.mojo.Architecture;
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
import java.util.ArrayList;
import java.util.List;
import java.util.zip.ZipInputStream;

/**
 * Renderer native libraries (LTW / Mesa) yang tidak dibundel di APK.
 * Diunduh sekali saat launcher dibuka, lalu diekstrak ke filesDir/renderer-libs/<abi>/.
 * JVM menjangkaunya lewat JREUtils.setLibraryOverrides() + java.library.path.
 */
public final class RendererLibs {
    private static final String TAG = "RendererLibs";
    private static final String BASE =
            "https://github.com/Novz1221/MojoExtended-1.0/releases/download/launcher-libs/";
    private static final String[] AARS = {"ltw.aar", "mesa.aar"};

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
        done = true; // satu percobaan per proses; gagal memakai cache lokal kalau ada

        File dir = dir(ctx);
        if (!dir.isDirectory() && !dir.mkdirs()) {
            throw new IOException("gagal membuat folder renderer-libs");
        }

        for (String aar : AARS) {
            try {
                downloadAndExtract(aar, ctx, dir);
            } catch (IOException e) {
                failed = true;
                Log.w(TAG, "Gagal mengunduh " + aar + ": " + e);
            }
        }
    }

    private static String abi() {
        switch (Tools.DEVICE_ARCHITECTURE) {
            case Architecture.ARCH_ARM64: return "arm64-v8a";
            case Architecture.ARCH_ARM: return "armeabi-v7a";
            case Architecture.ARCH_X86_64: return "x86_64";
            case Architecture.ARCH_X86: return "x86";
            default: return null;
        }
    }

    public static File dir(Context ctx) {
        return new File(ctx.getFilesDir(), "renderer-libs/" + abi());
    }

    public static boolean exists(String name) {
        if (name == null) return false;
        return new File(Tools.NATIVE_LIB_DIR, name).exists();
    }

    public static boolean exists(Context ctx, String name) {
        if (name == null) return false;
        File local = new File(dir(ctx), name);
        return local.isFile() || new File(Tools.NATIVE_LIB_DIR, name).exists();
    }

    /** Nama-nama .so hasil unduhan, untuk JREUtils.setLibraryOverrides(). */
    public static String[] overrides(Context ctx) {
        File d = dir(ctx);
        String[] names = d.isDirectory() ? d.list((f, s) -> s.endsWith(".so")) : null;
        return names != null ? names : new String[0];
    }

    private static void downloadAndExtract(String aar, Context ctx, File outDir) throws IOException {
        String wantedAbi = abi();
        if (wantedAbi == null) return;

        HttpURLConnection conn = (HttpURLConnection) new URL(BASE + aar).openConnection();
        conn.setConnectTimeout(15_000);
        conn.setReadTimeout(60_000);
        conn.setInstanceFollowRedirects(true);
        String etag = conn.getHeaderField("ETag");
        File cache = new File(ctx.getFilesDir(), "renderer-libs/" + aar);
        File etagFile = new File(ctx.getFilesDir(), "renderer-libs/" + aar + ".etag");
        String localEtag = etagFile.isFile() ? readSmall(etagFile).trim() : "";

        boolean haveCache = cache.isFile() && cache.length() > 0;
        if (haveCache && etag != null && etag.equals(localEtag)) {
            conn.disconnect();
            extract(cache, outDir, wantedAbi);
            return;
        }

        File tmp = new File(cache.getAbsolutePath() + ".tmp");
        try (InputStream in = new BufferedInputStream(conn.getInputStream());
             FileOutputStream out = new FileOutputStream(tmp)) {
            byte[] buf = new byte[16384];
            int n;
            while ((n = in.read(buf)) > 0) out.write(buf, 0, n);
        } finally {
            conn.disconnect();
        }
        if (!tmp.renameTo(cache)) {
            if (cache.exists() && !cache.delete()) throw new IOException("gagal mengganti cache " + aar);
            if (!tmp.renameTo(cache)) throw new IOException("gagal menyimpan " + aar);
        }
        if (etag != null) {
            try (FileOutputStream out = new FileOutputStream(etagFile)) {
                out.write(etag.getBytes(StandardCharsets.UTF_8));
            }
        }
        extract(cache, outDir, wantedAbi);
    }

    private static void extract(File aar, File outDir, String abi) throws IOException {
        String prefix = "jni/" + abi + "/";
        try (ZipInputStream zip = new ZipInputStream(new FileInputStream(aar))) {
            java.util.zip.ZipEntry e;
            byte[] buf = new byte[16384];
            while ((e = zip.getNextEntry()) != null) {
                if (!e.getName().startsWith(prefix) || !e.getName().endsWith(".so")) continue;
                String name = e.getName().substring(prefix.length());
                if (name.contains("/") || name.contains("..")) continue;
                File target = new File(outDir, name);
                try (FileOutputStream out = new FileOutputStream(target)) {
                    int n;
                    while ((n = zip.read(buf)) > 0) out.write(buf, 0, n);
                }
                Log.i(TAG, "Extracted " + name);
            }
        }
    }

    private static String readSmall(File f) throws IOException {
        try (FileInputStream in = new FileInputStream(f);
             ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            byte[] buf = new byte[512];
            int n;
            while ((n = in.read(buf)) > 0) out.write(buf, 0, n);
            return new String(out.toByteArray(), StandardCharsets.UTF_8);
        }
    }

    public static boolean failed() {
        return failed;
    }
}
