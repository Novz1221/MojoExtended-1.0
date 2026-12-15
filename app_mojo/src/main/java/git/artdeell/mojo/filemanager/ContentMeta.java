package git.artdeell.mojo.filemanager;

import android.graphics.Bitmap;
import android.graphics.BitmapFactory;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.DataInputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.zip.GZIPInputStream;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;

/** Membaca nama, deskripsi, dan ikon dari mod / pack / world. Jalankan di thread latar. */
final class ContentMeta {
    private static final int MAX_BYTES = 4 * 1024 * 1024;
    private static final int ICON_PX = 96;

    String title;
    String description = "";
    Bitmap icon;

    static ContentMeta read(int type, ContentFiles.Entry entry) {
        ContentMeta meta = new ContentMeta();
        meta.title = entry.name().replaceAll("(?i)\\.(jar|zip)$", "");

        String[] nativeMeta = git.artdeell.mojo.utils.RustCore.contentMeta(entry.file, type, entry.name());
        if (nativeMeta != null && nativeMeta.length >= 3 && !nativeMeta[0].isEmpty()) {
            meta.title = nativeMeta[0];
            meta.description = nativeMeta[1];
            if (!nativeMeta[2].isEmpty()) {
                try {
                    if (entry.file.isDirectory()) meta.icon = image(new File(entry.file, nativeMeta[2]));
                    else try (ZipFile zip = new ZipFile(entry.file)) {
                        meta.icon = image(zip, nativeMeta[2]);
                    }
                } catch (Exception ignored) {
                    // Ikon rusak tidak boleh menggagalkan daftar konten.
                }
            }
            meta.description = meta.description.replaceAll("§.", "").replaceAll("\\s+", " ").trim();
            if (meta.description.isEmpty()) meta.description = entry.name();
            return meta;
        }

        try {
            if (type == ContentFiles.WORLDS) meta.readWorld(entry.file);
            else if (entry.file.isDirectory()) meta.readFolderPack(entry.file);
            else try (ZipFile zip = new ZipFile(entry.file)) {
                if (type == ContentFiles.MODS) meta.readMod(zip);
                else if (type == ContentFiles.TEXTURES) meta.readPack(zip);
            }
        } catch (Exception | OutOfMemoryError ignored) {
            // File rusak atau format tidak dikenal: tampilkan nama file saja
        }
        meta.description = meta.description.replaceAll("§.", "").replaceAll("\\s+", " ").trim();
        if (meta.description.isEmpty()) meta.description = entry.name();
        return meta;
    }

    private void readMod(ZipFile zip) throws Exception {
        String json = text(zip, "fabric.mod.json");
        if (json != null) {
            JSONObject mod = new JSONObject(json);
            title = mod.optString("name", title);
            description = mod.optString("description", "");
            Object path = mod.opt("icon");
            if (path instanceof JSONObject && ((JSONObject) path).keys().hasNext()) {
                JSONObject sizes = (JSONObject) path;
                path = sizes.optString(sizes.keys().next());
            }
            if (path instanceof String) icon = image(zip, (String) path);
            return;
        }
        json = text(zip, "quilt.mod.json");
        if (json != null) {
            JSONObject mod = new JSONObject(json).getJSONObject("quilt_loader").optJSONObject("metadata");
            if (mod == null) return;
            title = mod.optString("name", title);
            description = mod.optString("description", "");
            if (mod.opt("icon") instanceof String) icon = image(zip, mod.optString("icon"));
            return;
        }
        String toml = text(zip, "META-INF/neoforge.mods.toml");
        if (toml == null) toml = text(zip, "META-INF/mods.toml");
        if (toml != null) {
            title = tomlValue(toml, "displayName", title);
            description = tomlValue(toml, "description", "");
            String logo = tomlValue(toml, "logoFile", "");
            if (!logo.isEmpty()) icon = image(zip, logo);
            return;
        }
        json = text(zip, "mcmod.info");
        if (json != null) {
            JSONObject mod = json.trim().startsWith("[") ? new JSONArray(json).getJSONObject(0)
                    : new JSONObject(json).getJSONArray("modList").getJSONObject(0);
            title = mod.optString("name", title);
            description = mod.optString("description", "");
            String logo = mod.optString("logoFile", "");
            if (!logo.isEmpty()) icon = image(zip, logo);
        }
    }

    private static String tomlValue(String toml, String key, String fallback) {
        Matcher m = Pattern.compile("(?m)^\\s*" + key + "\\s*=\\s*(?:'''([\\s\\S]*?)'''|\"\"\"([\\s\\S]*?)\"\"\"|\"([^\"\\n]*)\"|'([^'\\n]*)')").matcher(toml);
        if (!m.find()) return fallback;
        for (int i = 1; i <= m.groupCount(); i++) if (m.group(i) != null) return m.group(i);
        return fallback;
    }

    private void readPack(ZipFile zip) throws Exception {
        icon = image(zip, "pack.png");
        packDescription(text(zip, "pack.mcmeta"));
    }

    private void readFolderPack(File dir) throws Exception {
        icon = image(new File(dir, "pack.png"));
        File mcmeta = new File(dir, "pack.mcmeta");
        if (mcmeta.isFile()) try (InputStream in = new FileInputStream(mcmeta)) {
            packDescription(new String(bytes(in), StandardCharsets.UTF_8));
        }
    }

    private void packDescription(String mcmeta) throws Exception {
        if (mcmeta == null) return;
        JSONObject pack = new JSONObject(mcmeta).optJSONObject("pack");
        if (pack != null && pack.opt("description") instanceof String) description = pack.optString("description");
    }

    private void readWorld(File dir) throws IOException {
        description = "World";
        icon = image(new File(dir, "icon.png"));
        File level = new File(dir, "level.dat");
        if (!level.isFile()) return;
        try (InputStream in = new GZIPInputStream(new FileInputStream(level))) {
            // Cari tag NBT bertipe String bernama "LevelName"
            byte[] data = bytes(in);
            byte[] tag = "\u0008\u0000\u0009LevelName".getBytes(StandardCharsets.ISO_8859_1);
            for (int i = 0; i + tag.length + 2 < data.length; i++) {
                int j = 0;
                while (j < tag.length && data[i + j] == tag[j]) j++;
                if (j != tag.length) continue;
                int start = i + tag.length;
                String name = new DataInputStream(new java.io.ByteArrayInputStream(data, start, data.length - start)).readUTF();
                if (!name.isEmpty()) title = name;
                description = "Folder: " + dir.getName();
                return;
            }
        }
    }

    private static byte[] bytes(InputStream in) throws IOException {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        byte[] buffer = new byte[8192];
        int read;
        while ((read = in.read(buffer)) != -1) {
            if (out.size() + read > MAX_BYTES) throw new IOException("Too large");
            out.write(buffer, 0, read);
        }
        return out.toByteArray();
    }

    private static byte[] entryBytes(ZipFile zip, String path) throws IOException {
        ZipEntry entry = zip.getEntry(path.startsWith("/") ? path.substring(1) : path);
        if (entry == null) return null;
        try (InputStream in = zip.getInputStream(entry)) {
            return bytes(in);
        }
    }

    private static String text(ZipFile zip, String path) throws IOException {
        byte[] data = entryBytes(zip, path);
        return data == null ? null : new String(data, StandardCharsets.UTF_8);
    }

    private static Bitmap image(ZipFile zip, String path) throws IOException {
        byte[] data = entryBytes(zip, path);
        return data == null ? null : decode(data);
    }

    private static Bitmap image(File file) throws IOException {
        if (!file.isFile()) return null;
        try (InputStream in = new FileInputStream(file)) {
            return decode(bytes(in));
        }
    }

    private static Bitmap decode(byte[] data) {
        BitmapFactory.Options options = new BitmapFactory.Options();
        options.inJustDecodeBounds = true;
        BitmapFactory.decodeByteArray(data, 0, data.length, options);
        options.inSampleSize = 1;
        while (Math.max(options.outWidth, options.outHeight) / options.inSampleSize > ICON_PX * 2) options.inSampleSize *= 2;
        options.inJustDecodeBounds = false;
        return BitmapFactory.decodeByteArray(data, 0, data.length, options);
    }
}
