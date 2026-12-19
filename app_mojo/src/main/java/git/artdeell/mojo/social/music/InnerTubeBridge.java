package git.artdeell.mojo.social.music;

import android.content.Context;
import android.util.Log;

import java.io.BufferedInputStream;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.lang.reflect.Field;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.util.Map;

import dalvik.system.DexClassLoader;

/**
 * Facade untuk mesin ekstraksi musik (innertubex + ktor).
 *
 * Kode Kotlin-nya tidak dibundel di APK. Ia di-build menjadi classes.dex terpisah oleh modul
 * :music_dex, diunggah ke release "music-dex", lalu diunduk/dimuat di sini saat menu musik dipakai.
 * Jika unduhan gagal, pemanggil (YouTubeMusicApi) masih punya jalur VR lama sebagai fallback.
 */
public final class InnerTubeBridge {
    private static final String TAG = "InnerTubeBridge";

    private static final String DEX_URL =
            "https://github.com/Novz1221/MojoExtended-1.0/releases/download/music-dex/music-engine.dex";
    private static final String ENGINE_CLASS = "git.artdeell.mojo.musicdex.MusicEngine";

    private static volatile Class<?> engineClass;
    private static volatile boolean loadFailed;

    private InnerTubeBridge() {}

    /** Hasil yang dibaca YouTubeMusicApi. Field-nya sengaja publik dan sederhana. */
    public static final class Resolved {
        public final String url;
        public final Map<String, String> headers;
        public final long length;
        public final long chunkBytes;
        public final boolean useChunks;
        public final String client;

        public Resolved(String url, Map<String, String> headers, long length,
                        long chunkBytes, boolean useChunks, String client) {
            this.url = url;
            this.headers = headers;
            this.length = length;
            this.chunkBytes = chunkBytes;
            this.useChunks = useChunks;
            this.client = client;
        }
    }

    private static synchronized Class<?> engine(Context ctx) throws IOException {
        if (engineClass != null) return engineClass;
        if (loadFailed) throw new IOException("mesin musik tidak tersedia");

        File dir = new File(ctx.getFilesDir(), "music-dex");
        File dex = new File(dir, "music-engine.dex");
        File etagFile = new File(dir, "etag");
        if (!dir.exists() && !dir.mkdirs()) {
            throw new IOException("gagal membuat folder music-dex");
        }

        try {
            String remoteEtag = fetchIfNeeded(dex, etagFile);
            if (remoteEtag != null) {
                Log.i(TAG, "Mesin musik diunduh (" + dex.length() + " bytes)");
            }

            File opt = new File(dir, "opt");
            if (!opt.exists() && !opt.mkdirs()) {
                throw new IOException("gagal membuat folder opt");
            }

            DexClassLoader loader = new DexClassLoader(
                    dex.getAbsolutePath(), opt.getAbsolutePath(), null, ctx.getClassLoader());
            engineClass = Class.forName(ENGINE_CLASS, true, loader);
            return engineClass;
        } catch (IOException e) {
            throw e;
        } catch (Throwable t) {
            loadFailed = true;
            throw new IOException("gagal memuat mesin musik: " + t, t);
        }
    }

    /** Mengunduh dex bila belum ada atau ETag berubah. Mengembalikan ETag bila benar-benar unduh. */
    private static String fetchIfNeeded(File dex, File etagFile) throws IOException {
        HttpURLConnection conn = (HttpURLConnection) new URL(DEX_URL).openConnection();
        conn.setConnectTimeout(15_000);
        conn.setReadTimeout(30_000);
        conn.setInstanceFollowRedirects(true);
        String etag = conn.getHeaderField("ETag");
        String localEtag = etagFile.isFile() ? readSmall(etagFile).trim() : "";

        if (dex.isFile() && dex.length() > 0 && etag != null && etag.equals(localEtag)) {
            conn.disconnect();
            return null;
        }

        File tmp = new File(dex.getAbsolutePath() + ".tmp");
        try (InputStream in = new BufferedInputStream(conn.getInputStream());
             FileOutputStream out = new FileOutputStream(tmp)) {
            byte[] buf = new byte[16384];
            int n;
            while ((n = in.read(buf)) > 0) out.write(buf, 0, n);
        } finally {
            conn.disconnect();
        }

        if (!tmp.renameTo(dex)) {
            if (dex.exists() && !dex.delete()) throw new IOException("gagal mengganti dex lama");
            if (!tmp.renameTo(dex)) throw new IOException("gagal menyimpan dex");
        }
        if (etag != null) {
            try (FileOutputStream out = new FileOutputStream(etagFile)) {
                out.write(etag.getBytes(StandardCharsets.UTF_8));
            }
        }
        return etag;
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

    private static Throwable cause(InvocationTargetException e) {
        Throwable c = e.getCause();
        return c != null ? c : e;
    }

    private static Method staticMethod(Class<?> cls, String name, Class<?>... params)
            throws IOException {
        try {
            return cls.getMethod(name, params);
        } catch (NoSuchMethodException e) {
            throw new IOException("metode musik tidak ditemukan: " + name, e);
        }
    }

    public static Resolved resolve(Context ctx, String videoId) throws Exception {
        Class<?> cls = engine(ctx);
        Object raw;
        try {
            raw = staticMethod(cls, "resolve", Context.class, String.class).invoke(null, ctx, videoId);
        } catch (InvocationTargetException e) {
            Throwable c = cause(e);
            if (c instanceof Exception) throw (Exception) c;
            throw new IOException(c);
        }

        try {
            return new Resolved(
                    field(raw, "url"),
                    field(raw, "headers"),
                    field(raw, "length"),
                    field(raw, "chunkBytes"),
                    field(raw, "useChunks"),
                    field(raw, "client"));
        } catch (ReflectiveOperationException e) {
            throw new IOException("hasil musik tidak sesuai: " + e, e);
        }
    }

    @SuppressWarnings("unchecked")
    private static <T> T field(Object obj, String name) throws ReflectiveOperationException {
        Field f = obj.getClass().getField(name);
        return (T) f.get(obj);
    }

    public static void markClientFailed(String videoId, String clientName) {
        try {
            staticMethod(engineClassOrNull(), "markClientFailed", String.class, String.class)
                    .invoke(null, videoId, clientName);
        } catch (Throwable t) {
            Log.w(TAG, "markClientFailed: " + t);
        }
    }

    public static boolean refreshAfterRejection(Context ctx) {
        try {
            Object r = staticMethod(engine(ctx), "refreshAfterRejection", Context.class)
                    .invoke(null, ctx);
            return r instanceof Boolean && (Boolean) r;
        } catch (Throwable t) {
            Log.w(TAG, "refreshAfterRejection: " + t);
            return false;
        }
    }

    private static Class<?> engineClassOrNull() {
        return engineClass;
    }
}
