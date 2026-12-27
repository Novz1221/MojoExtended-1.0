package gg.mojo.monitor;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.concurrent.atomic.AtomicBoolean;
import org.bukkit.plugin.java.JavaPlugin;

public final class MojoMonitor extends JavaPlugin {
    private final AtomicBoolean writing = new AtomicBoolean();
    private long previous;
    private Path directory;
    private boolean warned;

    @Override public void onEnable() {
        directory = getDataFolder().toPath();
        previous = System.nanoTime();
        getServer().getScheduler().runTaskTimer(this, () -> {
            long now = System.nanoTime();
            // Measure 60 actual server ticks on the main thread; file IO stays off-thread.
            double rate = Math.round(600_000_000_000d / (now - previous)) / 10d;
            previous = now;
            long timestamp = System.currentTimeMillis();
            if (writing.compareAndSet(false, true)) {
                getServer().getScheduler().runTaskAsynchronously(this, () -> publish(timestamp, rate));
            }
        }, 60L, 60L);
    }

    private static long freeMiB() {
        Path root = Path.of("/sys/fs/cgroup");
        boolean v2 = Files.exists(root.resolve("memory.max"));
        try {
            long limit = Long.parseLong(Files.readString(root.resolve(v2 ? "memory.max" : "memory/memory.limit_in_bytes")).trim());
            long used = Long.parseLong(Files.readString(root.resolve(v2 ? "memory.current" : "memory/memory.usage_in_bytes")).trim());
            // Unbounded cgroups cannot supply server-specific headroom.
            if (limit <= 0 || limit >= (1L << 60) || used < 0) return -1;
            return Math.max(0, limit - used) / 1048576;
        } catch (IOException | RuntimeException unavailable) { return -1; }
    }

    private void publish(long timestamp, double rate) {
        try {
            Files.createDirectories(directory);
            Path temp = directory.resolve("stats.tmp");
            Files.writeString(temp, "{\"timestamp\":" + timestamp + ",\"tps\":" + rate + ",\"freeMiB\":" + freeMiB() + "}");
            Files.move(temp, directory.resolve("stats.json"), StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
            warned = false;
        } catch (IOException failure) {
            if (!warned) getLogger().warning("Cannot write monitor snapshot: " + failure.getMessage());
            warned = true;
        } finally { writing.set(false); }
    }
}
