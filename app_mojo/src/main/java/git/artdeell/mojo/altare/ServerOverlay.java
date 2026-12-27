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
import git.artdeell.mojo.R;
import android.text.SpannableStringBuilder;
import android.text.style.ForegroundColorSpan;
import java.io.*;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Locale;
import org.json.JSONObject;

/** Non-interactive HUD. The launcher and game run in separate Android processes. */
public final class ServerOverlay {
    static final class Settings {
        boolean enabled, background = true, state = true, memory = true, ping = true, tps = true, vertical;
        int position = 0, size = 14, interval = 5000, opacity = 45;
        String address = "", server = "";

        private static AtomicFile file(Context context) {
            return new AtomicFile(new File(context.getNoBackupFilesDir(), "server-overlay.json"));
        }

        static Settings read(Context context) {
            Settings s = new Settings();
            try {
                JSONObject data = new JSONObject(new String(file(context).readFully(), StandardCharsets.UTF_8));
                s.enabled = data.optBoolean("enabled");
                s.background = data.optBoolean("background", true);
                s.state = data.optBoolean("state", true);
                s.opacity = Math.max(0, Math.min(100, data.optInt("opacity", 45)));
                s.server = data.optString("server");
                s.memory = data.optBoolean("memory", true);
                s.ping = data.optBoolean("ping", true);
                s.tps = data.optBoolean("tps", true);
                s.vertical = data.optBoolean("vertical");
                s.position = Math.max(0, Math.min(8, data.optInt("position")));
                s.size = Math.max(9, Math.min(28, data.optInt("size", 14)));
                s.interval = Math.max(3000, Math.min(30000, data.optInt("interval", 5000)));
                s.address = data.optString("address");
            } catch (Exception ignored) { return new Settings(); }
            return s;
        }

        boolean save(Context context) {
            AtomicFile target = file(context);
            FileOutputStream out = null;
            try {
                JSONObject data = new JSONObject().put("enabled", enabled).put("background", background)
                        .put("state", state).put("memory", memory).put("ping", ping).put("tps", tps)
                        .put("opacity", opacity).put("server", enabled ? server : "")
                        .put("vertical", vertical).put("position", position).put("size", size)
                        .put("interval", interval).put("address", enabled ? address : "");
                out = target.startWrite();
                out.write(data.toString().getBytes(StandardCharsets.UTF_8));
                target.finishWrite(out);
                return true;
            } catch (Exception error) {
                if (out != null) target.failWrite(out);
                return false;
            }
        }

        CharSequence format(Context context, int online, long mb, long ms, double rate) {
            ArrayList<String> parts = new ArrayList<>();
            if (state) parts.add(online > 0 ? "● Online" : online == 0 ? context.getString(R.string.hud_unreachable) : "● …");
            if (memory) parts.add(context.getString(R.string.hud_memory) + " " + (mb >= 0 ? mb + " MiB" : "—"));
            if (tps) parts.add("TPS " + (rate < 0 ? "—" : String.format(Locale.getDefault(), "%.1f", rate)));
            if (ping) parts.add("Ping " + (ms < 0 ? "—" : ms + " ms"));
            SpannableStringBuilder text = new SpannableStringBuilder(android.text.TextUtils.join(vertical ? "\n" : "   ·   ", parts));
            if (state) text.setSpan(new ForegroundColorSpan(online > 0 ? 0xff81f5b7 : online == 0 ? 0xffffaa94 : 0xffffde87), 0, parts.get(0).length(), 33);
            return text;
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
            bg.setColor(background ? Math.round(opacity * 2.55f) << 24 : 0);
            bg.setCornerRadius(gap * 1.6f);
            view.setBackground(bg);
        }
    }

    private final FrameLayout parent;
    private final TextView hud;
    private final Handler main = new Handler(Looper.getMainLooper());
    private Settings settings;

    public ServerOverlay(FrameLayout parent) {
        this.parent = parent;
        hud = new TextView(parent.getContext());
        hud.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
    }

    public void stop() {
        main.removeCallbacksAndMessages(null);
        settings = null;
        parent.removeView(hud);
    }

    public void reload() {
        stop();
        Settings s = Settings.read(parent.getContext());
        if (!s.enabled || !(s.state || s.memory || s.ping || s.tps)) return;
        settings = s;
        s.style(hud, false);
        parent.addView(hud);
        hud.setText(s.format(parent.getContext(), -1, -1, -1, -1));
        sampleServer(s, new Monitor(parent.getContext()));
    }

    private void sampleServer(Settings s, Monitor monitor) {
        MojoApplication.sExecutorService.execute(() -> {
            MinecraftStatus status = null;
            if (!s.address.isEmpty() && (s.state || s.ping || s.tps)) {
                try { status = MinecraftStatus.fetch(s.address); } catch (Exception ignored) {}
            }
            JSONObject stats = (s.memory || s.tps) && !s.server.isEmpty() ? monitor.read(s.server) : null;
            long free = stats == null ? -1 : stats.optLong("freeMiB", -1);
            double rate = stats == null ? -1 : stats.optDouble("tps", -1);
            if (!(rate >= 0 && Double.isFinite(rate))) rate = status == null ? -1 : status.tps;
            CharSequence text = s.format(parent.getContext(), (status != null && !status.offline) || stats != null ? 1 : 0,
                    free, status == null ? -1 : status.response, rate);
            main.post(() -> {
                if (settings != s) return;
                hud.setText(text);
                main.postDelayed(() -> sampleServer(s, monitor), s.interval);
            });
        });
    }

    static final class Monitor {
        private final Context context;
        private AltareApi client;
        private long retryAfter;

        Monitor(Context context) { this.context = context; }

        JSONObject read(String server) {
            if (android.os.SystemClock.elapsedRealtime() < retryAfter) return null;
            try {
                if (client == null) {
                    String token = new TokenStore(context).load();
                    if (token == null) throw new IOException("no_token");
                    AltareApi candidate = new AltareApi(token);
                    candidate.connect();
                    if (!candidate.can("files")) throw new IOException("no_files_scope");
                    client = candidate;
                }
                String path = android.net.Uri.encode("/plugins/MojoMonitor/stats.json");
                JSONObject data = new JSONObject(client.get(server, "/files/contents?path=" + path).getString("content"));
                long age = System.currentTimeMillis() - data.optLong("timestamp", -1);
                return age >= -60000 && age <= 60000 ? data : null;
            } catch (Exception unavailable) {
                if (unavailable instanceof AltareApi.Failure failure && failure.code == 401) client = null;
                // Retry on the next refresh; a temporary 404 or network drop must not disable metrics for a minute.
                retryAfter = android.os.SystemClock.elapsedRealtime() + 3000;
                return null;
            }
        }

        public String diagnose(String server) {
            try {
                String token = new TokenStore(context).load();
                if (token == null) return "Token Altare belum diingat. Aktifkan Ingat token lalu hubungkan ulang.";
                AltareApi candidate = new AltareApi(token);
                candidate.connect();
                if (!candidate.can("files")) return "Token tidak memiliki izin servers:files.";
                client = candidate;
                String path = android.net.Uri.encode("/plugins/MojoMonitor/stats.json");
                JSONObject data = new JSONObject(candidate.get(server, "/files/contents?path=" + path).getString("content"));
                long age = System.currentTimeMillis() - data.optLong("timestamp", -1);
                if (age < -60000 || age > 60000) return "stats.json terlalu lama. Restart server.";
                return "MojoMonitor terdeteksi · TPS " + data.optDouble("tps") + " · RAM bebas " + data.optLong("freeMiB") + " MiB";
            } catch (Exception failure) {
                if (failure instanceof AltareApi.Failure api && api.code == 404)
                    return "MojoMonitor/stats.json belum ada. Pastikan plugin aktif dan server sudah restart.";
                return "Gagal membaca MojoMonitor: " + failure.getMessage();
            }
        }
    }
}
