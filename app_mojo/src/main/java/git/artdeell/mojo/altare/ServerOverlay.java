package git.artdeell.mojo.altare;

import android.content.Context;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.os.Handler;
import android.os.Looper;
import android.util.AtomicFile;
import android.view.Gravity;
import android.view.View;
import android.widget.FrameLayout;
import android.widget.TextView;
import git.artdeell.mojo.MojoApplication;
import git.artdeell.mojo.utils.RustCore;
import java.io.*;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Locale;
import org.json.JSONObject;

/** Non-interactive HUD. The launcher and game run in separate Android processes. */
public final class ServerOverlay {
    static final class Settings {
        boolean enabled, background = true, fps = true, memory = true, ping = true, tps, vertical;
        int position = 0, size = 14, interval = 1000;
        String address = "";

        private static AtomicFile file(Context context) {
            return new AtomicFile(new File(context.getNoBackupFilesDir(), "server-overlay.json"));
        }

        static Settings read(Context context) {
            Settings s = new Settings();
            try {
                JSONObject data = new JSONObject(new String(file(context).readFully(), StandardCharsets.UTF_8));
                s.enabled = data.optBoolean("enabled");
                s.background = data.optBoolean("background", true);
                s.fps = data.optBoolean("fps", true);
                s.memory = data.optBoolean("memory", true);
                s.ping = data.optBoolean("ping", true);
                s.tps = data.optBoolean("tps");
                s.vertical = data.optBoolean("vertical");
                s.position = Math.max(0, Math.min(8, data.optInt("position")));
                s.size = Math.max(9, Math.min(28, data.optInt("size", 14)));
                s.interval = Math.max(250, Math.min(5000, data.optInt("interval", 1000)));
                s.address = data.optString("address");
            } catch (Exception ignored) { return new Settings(); }
            return s;
        }

        boolean save(Context context) {
            AtomicFile target = file(context);
            FileOutputStream out = null;
            try {
                JSONObject data = new JSONObject().put("enabled", enabled).put("background", background)
                        .put("fps", fps).put("memory", memory).put("ping", ping).put("tps", tps)
                        .put("vertical", vertical).put("position", position).put("size", size)
                        .put("interval", interval).put("address", enabled && (ping || tps) ? address : "");
                out = target.startWrite();
                out.write(data.toString().getBytes(StandardCharsets.UTF_8));
                target.finishWrite(out);
                return true;
            } catch (Exception error) {
                if (out != null) target.failWrite(out);
                return false;
            }
        }

        String format(int frames, long mb, long ms, double rate) {
            ArrayList<String> parts = new ArrayList<>();
            if (fps) parts.add("FPS " + (frames > 0 ? frames : "—"));
            if (memory) parts.add("RAM " + (mb > 0 ? mb + " MB" : "—"));
            if (tps) parts.add("TPS " + (rate < 0 ? "—" : String.format(Locale.getDefault(), "%.1f", rate)));
            if (ping) parts.add("Ping " + (ms < 0 ? "—" : ms + " ms"));
            return android.text.TextUtils.join(vertical ? "\n" : "   ", parts);
        }

        void style(TextView view, boolean preview) {
            float density = view.getResources().getDisplayMetrics().density;
            int gap = Math.round(7 * density);
            int[] x = {Gravity.LEFT, Gravity.CENTER_HORIZONTAL, Gravity.RIGHT};
            int[] y = {Gravity.TOP, Gravity.CENTER_VERTICAL, Gravity.BOTTOM};
            FrameLayout.LayoutParams p = new FrameLayout.LayoutParams(-2, -2, x[position % 3] | y[position / 3]);
            p.setMargins(gap, gap, gap, gap);
            view.setLayoutParams(p);
            view.setPadding(gap, gap / 2, gap, gap / 2);
            view.setTextSize(size * (preview ? .65f : 1f));
            view.setTextColor(0xffffffff);
            view.setTypeface(Typeface.DEFAULT_BOLD);
            view.setShadowLayer(3, 0, 1, 0xff000000);
            GradientDrawable bg = new GradientDrawable();
            bg.setColor(background ? 0xc2161b2a : 0);
            bg.setCornerRadius(gap);
            view.setBackground(bg);
        }
    }

    private final FrameLayout parent;
    private final TextView hud;
    private final Handler main = new Handler(Looper.getMainLooper());
    private Settings settings;
    private MinecraftStatus status;
    private long memory;

    public ServerOverlay(FrameLayout parent) {
        this.parent = parent;
        hud = new TextView(parent.getContext());
        hud.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
    }

    public void stop() {
        main.removeCallbacksAndMessages(null);
        settings = null;
        status = null;
        parent.removeView(hud);
    }

    public void reload() {
        stop();
        Settings s = Settings.read(parent.getContext());
        if (!s.enabled || !(s.fps || s.memory || s.ping || s.tps)) return;
        settings = s;
        s.style(hud, false);
        parent.addView(hud);
        if ((s.ping || s.tps) && !s.address.isEmpty()) sampleServer(s);
        update();
    }

    private void sampleServer(Settings s) {
        MojoApplication.sExecutorService.execute(() -> {
            MinecraftStatus result;
            try { result = MinecraftStatus.fetch(s.address); }
            catch (Exception unavailable) { result = null; }
            MinecraftStatus value = result;
            main.post(() -> {
                if (settings != s) return;
                status = value;
                main.postDelayed(() -> sampleServer(s), Math.max(3000, s.interval));
            });
        });
    }

    private void update() {
        Settings s = settings;
        if (s == null) return;
        if (s.memory) {
            MojoApplication.sExecutorService.execute(() -> {
                long mb = residentMb();
                main.post(() -> {
                    if (settings == s) { memory = mb; render(s); }
                });
            });
        } else render(s);
    }

    private void render(Settings s) {
        String text = s.format(s.fps ? RustCore.gameFps() : 0, memory,
                status == null ? -1 : status.response, status == null ? -1 : status.tps);
        if (!text.contentEquals(hud.getText())) hud.setText(text);
        main.postDelayed(this::update, s.interval);
    }

    // RSS includes the embedded Java VM and native allocations, unlike the ART heap alone.
    private static long residentMb() {
        try (BufferedReader reader = new BufferedReader(new FileReader("/proc/self/status"))) {
            String line;
            while ((line = reader.readLine()) != null) {
                if (line.startsWith("VmRSS:")) return Long.parseLong(line.trim().split("\\s+")[1]) / 1024;
            }
        } catch (IOException | RuntimeException ignored) { }
        return 0;
    }
}
