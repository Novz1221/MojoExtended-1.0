package git.artdeell.mojo.filemanager;

import git.artdeell.mojo.utils.RustCore;

import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Enumeration;
import java.util.List;
import java.util.Locale;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;

/**
 * Operasi file untuk menu Manage File (tanpa kode Android).
 * File dimatikan dengan akhiran ".disabled"; folder (world / pack berbentuk folder)
 * dipindah ke "nama-folder_disabled", karena Minecraft tetap membaca folder walau diganti namanya.
 */
public final class ContentFiles {
    public static final int MODS = 0, TEXTURES = 1, WORLDS = 2, SHADERS = 3;
    private static final String[] FOLDERS = {"mods", "resourcepacks", "saves", "shaderpacks"};
    private static final String OFF = ".disabled";

    public static final class Entry {
        public final File file;
        public final boolean enabled;

        Entry(File file, boolean enabled) {
            this.file = file;
            this.enabled = enabled;
        }

        /** Nama file tanpa akhiran .disabled */
        public String name() {
            String n = file.getName();
            return !enabled && n.toLowerCase(Locale.ROOT).endsWith(OFF) && file.isFile()
                    ? n.substring(0, n.length() - OFF.length()) : n;
        }
    }

    private ContentFiles() {}

    public static String folder(int type) {
        return FOLDERS[type];
    }

    private static File dir(File game, int type, boolean enabled) {
        return new File(game, enabled ? FOLDERS[type] : FOLDERS[type] + "_disabled");
    }

    private static String extension(int type) {
        return type == MODS ? ".jar" : ".zip";
    }

    public static List<Entry> list(File game, int type) {
        List<Entry> result = new ArrayList<>();
        if (type == MODS) {
            File folder = dir(game, type, true);
            String[] mods = RustCore.cachedMods(folder);
            if (mods == null) mods = RustCore.listMods(folder);
            if (mods != null) {
                for (String row : mods) {
                    result.add(new Entry(new File(folder, row.substring(1)), row.charAt(0) == '1'));
                }
                return result;
            }
        }
        File[] active = dir(game, type, true).listFiles();
        if (active != null) for (File f : active) {
            if (f.getName().startsWith(".")) continue;
            if (f.isDirectory()) {
                if (type != MODS) result.add(new Entry(f, true));
                continue;
            }
            if (type == WORLDS) continue;
            String n = f.getName().toLowerCase(Locale.ROOT);
            if (n.endsWith(extension(type))) result.add(new Entry(f, true));
            else if (n.endsWith(extension(type) + OFF)) result.add(new Entry(f, false));
        }
        File[] inactive = dir(game, type, false).listFiles();
        if (inactive != null && type != MODS) for (File f : inactive) {
            if (f.isDirectory() && !f.getName().startsWith(".")) result.add(new Entry(f, false));
        }
        Collections.sort(result, (a, b) -> a.name().compareToIgnoreCase(b.name()));
        return result;
    }

    public static void toggle(File game, int type, Entry entry) throws IOException {
        if (type == MODS && RustCore.toggleMod(entry.file)) return;
        File target;
        if (entry.file.isDirectory()) {
            File parent = dir(game, type, !entry.enabled);
            if (!parent.isDirectory() && !parent.mkdirs()) throw new IOException("Gagal membuat " + parent.getName());
            target = new File(parent, entry.file.getName());
        } else {
            target = new File(entry.file.getParentFile(), entry.enabled ? entry.name() + OFF : entry.name());
        }
        if (target.exists()) throw new IOException("Sudah ada file bernama sama: " + target.getName());
        if (!entry.file.renameTo(target)) throw new IOException("Gagal mengubah " + entry.name());
    }

    private static String safeName(String name) throws IOException {
        String safe = name == null ? "" : name.replaceAll("[\\\\/:*?\"<>|\\p{Cntrl}]", "_").trim();
        while (safe.startsWith(".")) safe = safe.substring(1);
        if (safe.isEmpty()) throw new IOException("Nama file tidak valid");
        return safe;
    }

    /** Salin mod / texture pack / shader pack. Tidak menimpa file yang sudah ada. */
    public static void importFile(File game, int type, String fileName, InputStream in) throws IOException {
        String name = safeName(fileName);
        if (!name.toLowerCase(Locale.ROOT).endsWith(extension(type))) {
            throw new IOException(name + ": harus file " + extension(type));
        }
        File folder = dir(game, type, true);
        if (!folder.isDirectory() && !folder.mkdirs()) throw new IOException("Gagal membuat " + folder.getName());
        File target = new File(folder, name);
        if (target.exists() || new File(folder, name + OFF).exists()) throw new IOException(name + ": sudah ada");
        File part = new File(folder, name + ".part");
        try {
            try (OutputStream out = new FileOutputStream(part)) {
                copy(in, out);
            }
            if (!part.renameTo(target)) throw new IOException("Gagal menyimpan " + name);
        } finally {
            if (part.exists()) part.delete();
        }
    }

    /** Ekstrak world .zip ke saves/. temp harus folder kosong yang belum ada, di penyimpanan yang sama. */
    public static void importWorld(File game, String fileName, File zip, File temp) throws IOException {
        try (ZipFile zipFile = new ZipFile(zip)) {
            // level.dat yang paling dangkal menentukan folder world di dalam zip
            String root = null;
            Enumeration<? extends ZipEntry> entries = zipFile.entries();
            while (entries.hasMoreElements()) {
                String n = entries.nextElement().getName();
                if (!n.equals("level.dat") && !n.endsWith("/level.dat")) continue;
                String prefix = n.substring(0, n.length() - "level.dat".length());
                if (root == null || prefix.length() < root.length()) root = prefix;
            }
            if (root == null) throw new IOException(fileName + ": bukan world (level.dat tidak ada)");

            if (!temp.mkdirs()) throw new IOException("Gagal membuat folder sementara");
            String tempPath = temp.getCanonicalPath() + File.separator;
            entries = zipFile.entries();
            while (entries.hasMoreElements()) {
                ZipEntry e = entries.nextElement();
                if (e.isDirectory() || !e.getName().startsWith(root)) continue;
                File out = new File(temp, e.getName().substring(root.length()));
                if (!out.getCanonicalPath().startsWith(tempPath)) throw new IOException("Isi zip tidak aman");
                File parent = out.getParentFile();
                if (!parent.isDirectory() && !parent.mkdirs()) throw new IOException("Gagal membuat folder");
                try (InputStream in = zipFile.getInputStream(e); OutputStream os = new FileOutputStream(out)) {
                    copy(in, os);
                }
            }

            String base = root.isEmpty() ? fileName.replaceAll("(?i)\\.zip$", "")
                    : new File(root).getName();
            base = safeName(base);
            File saves = dir(game, WORLDS, true);
            if (!saves.isDirectory() && !saves.mkdirs()) throw new IOException("Gagal membuat saves");
            File target = new File(saves, base);
            for (int i = 2; target.exists() || new File(dir(game, WORLDS, false), target.getName()).exists(); i++) {
                target = new File(saves, base + " (" + i + ")");
            }
            if (!temp.renameTo(target)) throw new IOException("Gagal menyimpan world");
        } finally {
            if (temp.exists()) delete(temp);
        }
    }

    /** Hapus file atau folder. Symlink hanya dihapus tautannya. */
    public static void delete(File file) throws IOException {
        boolean link = !file.getCanonicalFile().equals(
                new File(file.getParentFile().getCanonicalFile(), file.getName()));
        File[] children = link ? null : file.listFiles();
        if (children != null) for (File child : children) delete(child);
        if (!file.delete() && file.exists()) throw new IOException("Gagal menghapus " + file.getName());
    }

    private static void copy(InputStream in, OutputStream out) throws IOException {
        byte[] buffer = new byte[16384];
        int read;
        while ((read = in.read(buffer)) != -1) out.write(buffer, 0, read);
    }
}
