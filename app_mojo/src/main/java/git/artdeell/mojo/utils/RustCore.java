package git.artdeell.mojo.utils;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import git.artdeell.mojo.JVersionList;
import git.artdeell.mojo.value.ClientInfo;
import git.artdeell.mojo.value.DependentLibrary;
import git.artdeell.mojo.value.ExtractSettings;
import git.artdeell.mojo.value.LibraryArtifact;
import git.artdeell.mojo.value.MoJsonRule;
import git.artdeell.mojo.utils.maven.MavenName;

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
    private static native long recordingStep(java.nio.ByteBuffer state, int operation, long value);

    /** Long.MIN_VALUE asks the recorder to keep using the same buffer through its Java fallback. */
    public static long stepRecording(java.nio.ByteBuffer state, int operation, long value) {
        if (!available) return Long.MIN_VALUE;
        try {
            return recordingStep(state, operation, value);
        } catch (UnsatisfiedLinkError olderLibrary) {
            return Long.MIN_VALUE;
        }
    }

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

    /** options.txt yang di-cache Rust; pasangan key\0value, null bila Rust tidak tersedia. */
    public static String[] cachedOptions(File file) {
        if (!available || file == null) return null;
        return records(37, file.getAbsolutePath() + '\0' + file.lastModified() + '\0' + file.length());
    }

    /** Daftar mod yang di-cache Rust; null bila Rust tidak tersedia. */
    public static String[] cachedMods(File dir) {
        if (!available || dir == null) return null;
        String[] files = dir.list();
        int count = files == null ? 0 : files.length;
        return records(38, dir.getAbsolutePath() + '\0' + dir.lastModified() + '\0' + count);
    }

    /** Playlist: 5 field per lagu (id, title, artist, thumb, duration). */
    public static String[] musicPlaylist(String json) {
        if (!available || json == null) return null;
        return records(39, json);
    }

    /** Riwayat pencarian: satu string per field. */
    public static String[] musicHistory(String json) {
        if (!available || json == null) return null;
        return records(40, json);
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

    /** `year\0month\0day\0END`, atau null kalau formatnya bukan yyyy-MM-dd. */
    public static String[] dateParts(String iso) {
        return records(12, iso);
    }

    /** Substitusi `${key}` memakai Rust; null kalau Rust tidak tersedia. */
    public static String insertJsonValue(String value, Map<String, String> values) {
        if (!available || value == null || values == null || values.isEmpty()) return null;
        StringBuilder input = new StringBuilder(value);
        for (Map.Entry<String, String> entry : values.entrySet()) {
            input.append('\0').append(entry.getKey()).append('\0')
                    .append(entry.getValue() == null ? "" : entry.getValue());
        }
        input.append("\0END");
        byte[] result = query(13, input.toString());
        return result == null ? null : new String(result, StandardCharsets.UTF_8);
    }

    /** Evaluasi rules library di Rust. `allow`/`disallow`, atau null kalau Rust tidak tersedia. */
    public static String ruleSetCheck(MoJsonRule[] rules, String deviceArch) {
        if (!available || rules == null || rules.length == 0) return null;
        StringBuilder input = new StringBuilder().append(deviceArch == null ? "" : deviceArch)
                .append('\0').append(rules.length).append('\0');
        for (MoJsonRule rule : rules) {
            MoJsonRule.OSDescriptor os = rule == null ? null : rule.os;
            input.append(rule == null || rule.action == null ? "" : rule.action).append('\0')
                    .append(os == null || os.name == null ? "" : os.name).append('\0')
                    .append(os == null || os.version == null ? "" : os.version).append('\0')
                    .append(os == null || os.arch == null ? "" : os.arch).append('\0');
        }
        byte[] result = query(14, input.toString());
        return result == null ? null : new String(result, StandardCharsets.UTF_8);
    }

    // --- MathUtils: null berarti Rust tidak tersedia, pemanggil memakai fallback Java ---

    public static Float mathMap(float x, float inMin, float inMax, float outMin, float outMax) {
        byte[] result = query(15, x + "\0" + inMin + "\0" + inMax + "\0" + outMin + "\0" + outMax);
        return parseFloat(result);
    }

    public static Float mathDist4(float x1, float y1, float x2, float y2) {
        return parseFloat(query(16, x1 + "\0" + y1 + "\0" + x2 + "\0" + y2));
    }

    public static Float mathDist2(float dx, float dy) {
        return parseFloat(query(17, dx + "\0" + dy));
    }

    /** @return [index, rank], array kosong bila tidak ada, null bila Rust tidak tersedia. */
    public static int[] mathFindNearestPositive(int target, int[] values) {
        if (values == null) return null;
        StringBuilder input = new StringBuilder().append(target).append('\0').append(values.length);
        for (int value : values) input.append('\0').append(value);
        byte[] result = query(18, input.toString());
        if (result == null) return null;
        if (result.length == 0) return new int[0];
        String[] parts = new String(result, StandardCharsets.UTF_8).split("\0");
        if (parts.length < 2) return null;
        try {
            return new int[]{Integer.parseInt(parts[0]), Integer.parseInt(parts[1])};
        } catch (NumberFormatException ignored) {
            return null;
        }
    }

    /** @return 0 bila nilai pertama <= kedua, 1 jika tidak; null bila Rust tidak tersedia. */
    public static Integer mathObjectMin(int first, int second) {
        byte[] result = query(19, first + "\0" + second);
        if (result == null) return null;
        try {
            return Integer.parseInt(new String(result, StandardCharsets.UTF_8));
        } catch (NumberFormatException ignored) {
            return null;
        }
    }

    private static Float parseFloat(byte[] result) {
        if (result == null) return null;
        try {
            return Float.parseFloat(new String(result, StandardCharsets.UTF_8));
        } catch (NumberFormatException ignored) {
            return null;
        }
    }

    // --- GameVersions ---

    /** @return versi terdeteksi, "" bila tidak ada, null bila Rust tidak tersedia. */
    public static String gameVersionDetect(String versionId) {
        byte[] result = query(20, versionId);
        return result == null ? null : new String(result, StandardCharsets.UTF_8);
    }

    /** @return "1" legacy, "0" modern, "" tidak diketahui, null bila Rust tidak tersedia. */
    public static String gameVersionIsLegacy(String gameVersion) {
        byte[] result = query(21, gameVersion);
        return result == null ? null : new String(result, StandardCharsets.UTF_8);
    }

    // --- DateUtils ---

    /** @return epoch millis dari yyyy-MM-dd, atau -1 bila gagal, null bila Rust tidak tersedia. */
    public static Long releaseDateMillis(String releaseTime) {
        byte[] result = query(22, releaseTime);
        if (result == null || result.length == 0) return null;
        try {
            return Long.parseLong(new String(result, StandardCharsets.UTF_8));
        } catch (NumberFormatException ignored) {
            return null;
        }
    }

    /** `month` zero-based, sama seperti GregorianCalendar. */
    public static Boolean dateBefore(long dateMillis, int year, int month, int day) {
        byte[] result = query(23, dateMillis + "\0" + year + "\0" + month + "\0" + day);
        if (result == null || result.length == 0) return null;
        String value = new String(result, StandardCharsets.UTF_8);
        if ("1".equals(value)) return true;
        if ("0".equals(value)) return false;
        return null;
    }

    // --- KeycodeUtils ---

    public static Integer keycodeValue(int index) {
        byte[] result = query(24, String.valueOf(index));
        return parseInt(result);
    }

    public static Integer keycodeIndex(int value) {
        byte[] result = query(25, String.valueOf(value));
        return parseInt(result);
    }

    public static String[] keycodeNames() {
        byte[] result = query(26, "");
        if (result == null || result.length == 0) return null;
        return new String(result, StandardCharsets.UTF_8).split("\0");
    }

    // --- SignatureCheckUtil ---

    /** @return 512 byte, array kosong bila salah panjang, null bila Rust tidak tersedia. */
    public static byte[] signatureDecode(String base64) {
        return query(27, base64);
    }

    public static Map<String, byte[]> signatureBundle(String bundle) {
        byte[] result = query(28, bundle);
        if (result == null) return null;
        String[] fields = new String(result, StandardCharsets.UTF_8).split("\0");
        Map<String, byte[]> map = new HashMap<>();
        for (int i = 0; i + 1 < fields.length; i += 2) {
            byte[] bytes = hexToBytes(fields[i + 1]);
            if (bytes != null) map.put(fields[i], bytes);
        }
        return map;
    }

    private static Integer parseInt(byte[] result) {
        if (result == null || result.length == 0) return null;
        try {
            return Integer.parseInt(new String(result, StandardCharsets.UTF_8));
        } catch (NumberFormatException ignored) {
            return null;
        }
    }

    private static byte[] hexToBytes(String hex) {
        if (hex == null || (hex.length() & 1) != 0) return null;
        byte[] out = new byte[hex.length() / 2];
        for (int i = 0; i < out.length; i++) {
            int high = Character.digit(hex.charAt(i * 2), 16);
            int low = Character.digit(hex.charAt(i * 2 + 1), 16);
            if (high < 0 || low < 0) return null;
            out[i] = (byte) ((high << 4) | low);
        }
        return out;
    }

    // --- MatrixUtils / cropper geometri ---

    public static float[] matrixTransform(float[] matrix, float[] rect) {
        if (matrix == null || matrix.length != 9 || rect == null || rect.length != 4) return null;
        StringBuilder input = new StringBuilder();
        for (float value : matrix) input.append(value).append('\0');
        for (float value : rect) input.append(value).append('\0');
        input.deleteCharAt(input.length() - 1);
        return floatArray(query(29, input.toString()), 4);
    }

    public static float[] matrixInverse(float[] matrix) {
        if (matrix == null || matrix.length != 9) return null;
        StringBuilder input = new StringBuilder();
        for (float value : matrix) input.append(value).append('\0');
        input.deleteCharAt(input.length() - 1);
        return floatArray(query(30, input.toString()), 9);
    }

    public static float[] cropperPrescale(float[] selection, int imageWidth, int imageHeight) {
        if (selection == null || selection.length != 4) return null;
        StringBuilder input = new StringBuilder();
        for (float value : selection) input.append(value).append('\0');
        input.append(imageWidth).append('\0').append(imageHeight);
        return floatArray(query(31, input.toString()), 9);
    }

    public static int[] cropperTargetSize(int width, int height, int maxSide) {
        byte[] result = query(32, width + "\0" + height + "\0" + maxSide);
        if (result == null || result.length == 0) return null;
        String[] parts = new String(result, StandardCharsets.UTF_8).split("\0");
        if (parts.length != 2) return null;
        try {
            return new int[]{Integer.parseInt(parts[0]), Integer.parseInt(parts[1])};
        } catch (NumberFormatException ignored) {
            return null;
        }
    }

    public static Integer cropperPickDimension(int mode, int size, int desired) {
        return parseInt(query(33, mode + "\0" + size + "\0" + desired));
    }

    // --- ContentApi helper murni ---

    public static String contentCapitalize(String value) {
        if (value == null) return null;
        byte[] result = query(34, value);
        return result == null ? null : new String(result, StandardCharsets.UTF_8);
    }

    public static String contentCompact(long value) {
        byte[] result = query(35, String.valueOf(value));
        return result == null ? null : new String(result, StandardCharsets.UTF_8);
    }

    public static Long contentParseTime(String iso) {
        if (iso == null) return null;
        byte[] result = query(36, iso);
        if (result == null || result.length == 0) return null;
        try {
            return Long.parseLong(new String(result, StandardCharsets.UTF_8));
        } catch (NumberFormatException ignored) {
            return null;
        }
    }

    private static float[] floatArray(byte[] result, int expected) {
        if (result == null || result.length == 0) return null;
        String[] parts = new String(result, StandardCharsets.UTF_8).split("\0");
        if (parts.length != expected) return null;
        try {
            float[] values = new float[expected];
            for (int i = 0; i < expected; i++) values[i] = Float.parseFloat(parts[i]);
            return values;
        } catch (NumberFormatException ignored) {
            return null;
        }
    }

    // --- LyricsClient: kunci/cache disk & pilih hasil LRCLIB ---

    public static String lyricsKey(String title, String artist, long durationMs) {
        byte[] result = query(41, title + "\0" + artist + "\0" + durationMs);
        return result == null ? null : new String(result, StandardCharsets.UTF_8);
    }

    /** @return isi lirik, "" bila tidak ada cache, null bila Rust tidak tersedia. */
    public static String lyricsRead(String dir, String key) {
        byte[] result = query(42, dir + "\0" + key);
        return result == null ? null : new String(result, StandardCharsets.UTF_8);
    }

    public static Boolean lyricsWrite(String dir, String key, String lrc) {
        byte[] result = query(43, dir + "\0" + key + "\0" + lrc);
        if (result == null) return null;
        String value = new String(result, StandardCharsets.UTF_8);
        if ("1".equals(value)) return true;
        if ("0".equals(value)) return false;
        return null;
    }

    /** @return lirik terpilih, "" bila tidak ada, null bila Rust tidak tersedia. */
    public static String lyricsPick(String body, long durationMs) {
        byte[] result = query(44, body + "\0" + durationMs);
        return result == null ? null : new String(result, StandardCharsets.UTF_8);
    }

    /** Versi individual + inheritsFrom sudah digabung Rust; objek dibangun tanpa Gson. */
    public static JVersionList.Version versionFile(String path, boolean skipInheriting) {
        byte[] data = query(9, path + '\0' + (skipInheriting ? '1' : '0'));
        return data == null ? null : parseVersion(new VersionCursor(data));
    }

    /** Parse satu objek versi dari JSON mentah memakai wire format Rust. */
    public static JVersionList.Version versionObject(String json) {
        byte[] data = query(10, json);
        return data == null ? null : parseVersion(new VersionCursor(data));
    }

    public static JVersionList.FileProperties fileProperties(String json) {
        byte[] data = query(11, json);
        if (data == null) return null;
        VersionCursor c = new VersionCursor(data);
        JVersionList.FileProperties p = new JVersionList.FileProperties();
        p.id = c.nullable();
        p.sha1 = c.nullable();
        p.url = c.nullable();
        p.size = c.longValue(0);
        return p;
    }

    private static final class VersionCursor {
        private final String[] fields;
        private int index;

        VersionCursor(byte[] data) {
            fields = new String(data, StandardCharsets.UTF_8).split("\0");
        }

        String str() {
            return index < fields.length ? fields[index++] : "";
        }

        String nullable() {
            String value = str();
            return value.isEmpty() ? null : value;
        }

        int intValue(int fallback) {
            try {
                String value = str();
                return value.isEmpty() ? fallback : Integer.parseInt(value);
            } catch (NumberFormatException e) {
                return fallback;
            }
        }

        long longValue(long fallback) {
            try {
                String value = str();
                return value.isEmpty() ? fallback : Long.parseLong(value);
            } catch (NumberFormatException e) {
                return fallback;
            }
        }

        boolean bool() {
            return "1".equals(str());
        }

        String[] strings() {
            int count = Math.max(0, intValue(0));
            String[] out = new String[count];
            for (int i = 0; i < count; i++) out[i] = str();
            return out;
        }

        MoJsonRule[] rules() {
            int count = Math.max(0, intValue(0));
            MoJsonRule[] out = new MoJsonRule[count];
            for (int i = 0; i < count; i++) {
                MoJsonRule rule = new MoJsonRule();
                rule.action = nullable();
                MoJsonRule.OSDescriptor os = new MoJsonRule.OSDescriptor();
                os.name = nullable();
                os.version = nullable();
                os.arch = nullable();
                rule.os = (os.name == null && os.version == null && os.arch == null) ? null : os;
                out[i] = rule;
            }
            return out;
        }

        Object[] args() {
            int count = Math.max(0, intValue(0));
            Object[] out = new Object[count];
            for (int i = 0; i < count; i++) {
                String tag = str();
                if ("S".equals(tag)) {
                    out[i] = str();
                } else {
                    JVersionList.Arguments.ArgValue value = new JVersionList.Arguments.ArgValue();
                    value.rules = rules();
                    value.value = nullable();
                    String[] values = strings();
                    value.values = values.length == 0 ? null : values;
                    out[i] = value;
                }
            }
            return out;
        }

        LibraryArtifact artifact() {
            LibraryArtifact artifact = new LibraryArtifact();
            artifact.sha1 = nullable();
            artifact.size = intValue(-1);
            artifact.url = nullable();
            artifact.path = nullable();
            return artifact;
        }

        Map<String, ClientInfo> downloads() {
            int count = Math.max(0, intValue(0));
            Map<String, ClientInfo> out = new HashMap<>();
            for (int i = 0; i < count; i++) {
                String key = str();
                ClientInfo info = new ClientInfo();
                info.sha1 = nullable();
                info.size = intValue(-1);
                info.url = nullable();
                out.put(key, info);
            }
            return out;
        }

        JVersionList.LoggingConfig logging() {
            String argument = str();
            String type = str();
            String id = str();
            String sha1 = str();
            String url = str();
            long size = longValue(0);
            if (argument.isEmpty() && type.isEmpty() && id.isEmpty()) return null;
            JVersionList.LoggingConfig config = new JVersionList.LoggingConfig();
            config.client = new JVersionList.LoggingConfig.LoggingClientConfig();
            config.client.argument = argument.isEmpty() ? null : argument;
            config.client.type = type.isEmpty() ? null : type;
            JVersionList.FileProperties file = new JVersionList.FileProperties();
            file.id = id.isEmpty() ? null : id;
            file.sha1 = sha1.isEmpty() ? null : sha1;
            file.url = url.isEmpty() ? null : url;
            file.size = size;
            config.client.file = file;
            return config;
        }

        JVersionList.AssetIndex assetIndex() {
            String id = str();
            if (id.isEmpty()) return null;
            JVersionList.AssetIndex index = new JVersionList.AssetIndex();
            index.id = id;
            index.sha1 = nullable();
            index.url = nullable();
            index.size = longValue(0);
            index.totalSize = longValue(0);
            return index;
        }

        JVersionList.JavaVersionInfo javaVersion() {
            String component = str();
            if (component.isEmpty()) return null;
            JVersionList.JavaVersionInfo info = new JVersionList.JavaVersionInfo();
            info.component = component;
            info.majorVersion = intValue(0);
            info.version = intValue(0);
            return info;
        }

        DependentLibrary[] libraries() {
            int count = Math.max(0, intValue(0));
            DependentLibrary[] out = new DependentLibrary[count];
            for (int i = 0; i < count; i++) {
                DependentLibrary library = new DependentLibrary();
                String name = str();
                library.name = name.isEmpty() ? null : MavenName.parse(name);
                // URL repositori library (mis. https://maven.fabricmc.net/).
                // Dipakai MoJsonDownloader.processRawLibrary untuk library yang
                // tidak punya downloads.artifact, seperti fabric-loader.
                library.url = nullable();
                library.sha1 = nullable();
                library.size = longValue(-1);
                LibraryArtifact artifact = artifact();
                if (artifact.sha1 != null || artifact.url != null || artifact.path != null || artifact.size != -1) {
                    library.downloads = new DependentLibrary.LibraryDownloads(artifact);
                }
                // Library tanpa "rules" harus null, bukan array kosong. Empty array
                // membuat MoJsonRule.ruleSetCheck() mengembalikan "disallow", sehingga
                // semua library normal (termasuk fabric-loader) diskip dari classpath.
                MoJsonRule[] parsedRules = rules();
                library.rules = parsedRules.length == 0 ? null : parsedRules;
                int nativeCount = Math.max(0, intValue(0));
                if (nativeCount > 0) {
                    library.natives = new HashMap<>();
                    for (int j = 0; j < nativeCount; j++) library.natives.put(str(), nullable());
                }
                int classifierCount = Math.max(0, intValue(0));
                if (classifierCount > 0) {
                    if (library.downloads == null) library.downloads = new DependentLibrary.LibraryDownloads(new LibraryArtifact());
                    library.downloads.classifiers = new DependentLibrary.LibraryClassifierMap();
                    for (int j = 0; j < classifierCount; j++) {
                        String key = str();
                        library.downloads.classifiers.put(key, artifact());
                    }
                }
                String[] excluded = strings();
                if (excluded.length > 0) {
                    library.extract = new ExtractSettings();
                    library.extract.exclude = new ArrayList<>();
                    for (String item : excluded) library.extract.exclude.add(item);
                }
                out[i] = library;
            }
            return out;
        }

        HashMap<String, String> environment() {
            int count = Math.max(0, intValue(0));
            HashMap<String, String> out = new HashMap<>();
            for (int i = 0; i < count; i++) out.put(str(), str());
            return out;
        }
    }

    private static JVersionList.Version parseVersion(VersionCursor c) {
        JVersionList.Version v = new JVersionList.Version();
        v.id = c.nullable();
        v.type = c.str();
        v.time = c.str();
        v.releaseTime = c.str();
        v.sha1 = c.nullable();
        v.url = c.nullable();
        v.size = c.longValue(0);
        v.assets = c.nullable();
        v.inheritsFrom = c.nullable();
        v.mainClass = c.nullable();
        v.minecraftArguments = c.nullable();
        v.minimumLauncherVersion = c.intValue(0);
        v.disableRendererChecks = c.bool();
        v.javaVersion = c.javaVersion();
        v.assetIndex = c.assetIndex();
        Map<String, ClientInfo> downloads = c.downloads();
        v.downloads = downloads.isEmpty() ? null : downloads;
        v.logging = c.logging();
        JVersionList.Arguments args = new JVersionList.Arguments();
        args.game = c.args();
        args.jvm = c.args();
        v.arguments = args;
        v.libraries = c.libraries();
        HashMap<String, String> environment = c.environment();
        v.environment = environment.isEmpty() ? null : environment;
        return v;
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
    private static native void gamepadJoystick(float x, float y, float[] out);
    private static native void gamepadDelta(double magnitude, double angle, double sensitivity,
                                            double maxAcceleration, long deltaNanos, java.nio.FloatBuffer out);
    private static native void huePixels(int width, int height, int[] out);
    private static native void svPixels(int width, int height, int base, int[] out);
    private static native void skinMesh(int face, float multiplier, float offset, float[] out);

    public static boolean fillSkinMesh(int face, float multiplier, float offset, float[] out) {
        if (!available || out == null || out.length < 8) return false;
        try {
            skinMesh(face, multiplier, offset, out);
            return true;
        } catch (Throwable t) {
            return false;
        }
    }

    public static boolean joystick(float x, float y, float[] out) {
        if (!available || out == null || out.length < 3) return false;
        try {
            gamepadJoystick(x, y, out);
            return true;
        } catch (Throwable t) {
            return false;
        }
    }

    public static boolean mouseDelta(double magnitude, double angle, double sensitivity,
                                     double maxAcceleration, long deltaNanos, java.nio.FloatBuffer out) {
        if (!available || out == null || !out.isDirect() || out.capacity() < 2) return false;
        try {
            gamepadDelta(magnitude, angle, sensitivity, maxAcceleration, deltaNanos, out);
            return true;
        } catch (Throwable t) {
            return false;
        }
    }

    public static int[] huePixels(int width, int height) {
        if (!available || width <= 0 || height <= 0) return null;
        int[] out = new int[width * height];
        try {
            huePixels(width, height, out);
            return out;
        } catch (Throwable t) {
            return null;
        }
    }

    public static int[] svPixels(int width, int height, int base) {
        if (!available || width <= 0 || height <= 0) return null;
        int[] out = new int[width * height];
        try {
            svPixels(width, height, base, out);
            return out;
        } catch (Throwable t) {
            return null;
        }
    }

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
