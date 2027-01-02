package git.artdeell.mojo.vulkan;

import android.content.Context;
import android.os.Build;
import android.os.Process;

import java.io.File;
import java.io.FileInputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.UUID;

import git.artdeell.mojo.Tools;
import git.artdeell.mojo.utils.DownloadUtils;
import git.artdeell.mojo.vulkan.driver.AdrenoDriver;

/** The pinned, opt-in PowerVR release; downloads never need a GitHub token. */
public final class PowerVrDriver {
    public static final String TITLE = "Vk1.4-PowerVr RegueGE8320 Experimental";
    private static final String URL = "https://github.com/Novz1221/PVR-A16/releases/download/"
            + "untagged-5dbd8d5677fae2c1e447/PVR-A16.7R-Mojo-Experimental-DDK1.13.5776728-arm64.zip";
    private static final String SHA256 = "1a003d94958d4f30ce08260232bf5040b9efc6f73ca00ae9398185a36297f7d4";
    private static final String HASH = UUID.nameUUIDFromBytes((
            "PVR-A16.7R Experimental GE8320 ARM64 (DDK 1.13.5776728) (Mesa 27.0.0-devel-A16.7R c196563)"
            + "::Novz1221 / Atomicxam / JimVulkan / Mesa").getBytes(StandardCharsets.UTF_8)).toString();

    private PowerVrDriver() {}

    public static boolean isSupported() {
        return Build.VERSION.SDK_INT >= 29 && Process.is64Bit()
                && java.util.Arrays.asList(Build.SUPPORTED_ABIS).contains("arm64-v8a");
    }

    public static AdrenoDriver installed() {
        AdrenoDriver driver = DriverManager.loadDriver(HASH);
        File root = driver == null ? null : DriverManager.getDriverRoot(driver);
        return root != null && new File(root, "libvulkan_powervr.so").isFile() ? driver : null;
    }

    public static synchronized AdrenoDriver download(Context context, Tools.DownloaderFeedback progress) throws Exception {
        if (!isSupported()) throw new IOException("This package requires Android 10+ and an ARM64 app.");
        File archive = File.createTempFile("powervr-", ".zip", context.getCacheDir());
        try {
            DownloadUtils.downloadFileMonitored(URL, archive, null, progress);
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            try (FileInputStream input = new FileInputStream(archive)) {
                byte[] buffer = new byte[65536];
                int size;
                while ((size = input.read(buffer)) != -1) digest.update(buffer, 0, size);
            }
            StringBuilder actual = new StringBuilder();
            for (byte b : digest.digest()) actual.append(String.format(java.util.Locale.ROOT, "%02x", b & 255));
            if (!SHA256.equals(actual.toString())) throw new IOException("Driver checksum mismatch.");
            try (FileInputStream input = new FileInputStream(archive)) {
                if (!HASH.equals(DriverManager.validateDriver(input))) throw new IOException("Invalid driver package.");
            }
            AdrenoDriver driver = DriverManager.installDriver(archive, true);
            if (driver == null || installed() == null) throw new IOException("Driver installation failed.");
            return driver;
        } finally {
            if (!archive.delete()) archive.deleteOnExit();
        }
    }
}
