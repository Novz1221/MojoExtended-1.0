package git.artdeell.mojo.altare;

import android.app.Activity;
import android.app.Dialog;
import android.content.res.ColorStateList;
import android.graphics.drawable.*;
import android.text.*;
import android.view.Gravity;
import android.view.Window;
import java.util.*;
import git.artdeell.mojo.utils.Fluid;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.graphics.Typeface;
import android.net.Uri;
import android.os.Build;
import android.text.InputType;
import android.view.View;
import android.view.WindowManager;
import android.widget.*;
import androidx.appcompat.app.AlertDialog;
import org.json.JSONArray;
import org.json.JSONObject;
import java.util.concurrent.Callable;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.function.Consumer;
import git.artdeell.mojo.LauncherActivity;
import git.artdeell.mojo.R;

/** Native dialog shared by the launcher and the in-game drawer. */
public final class ServerPanel {
    private final Activity host;
    private final TokenStore store;
    private final ExecutorService worker = Executors.newSingleThreadExecutor();
    private final Dialog dialog;
    private final TextView heading;
    private final Button previous;
    private final ProgressBar progress;
    private static final int INK = 0xff10151f, CARD = 0xff1e293b, MINT = 0xff73edc0,
            WHITE = 0xfff2f6ff, SUB = 0xffb6c5db, BLUE = 0xffa6baff, RED = 0xffffa5aa;
    private int generation;
    private final Map<String, ArrayList<MinecraftStatus>> history = new HashMap<>();
    private Runnable repeat;
    private final LinearLayout body;
    private final ScrollView scroll;
    private final TextView status;
    private AltareApi api;
    private JSONArray servers;
    private JSONObject selected;
    private String id, name;
    private Runnable back;
    private boolean busy;

    public ServerPanel(Activity activity) {
        host = activity;
        store = new TokenStore(host);
        dialog = new Dialog(host, android.R.style.Theme_Material_NoActionBar);
        dialog.requestWindowFeature(Window.FEATURE_NO_TITLE);
        LinearLayout root = column();
        root.setBackgroundColor(INK);
        int pad = Math.round(host.getResources().getDisplayMetrics().density * 18);
        root.setPadding(pad, pad / 2, pad, 0);
        androidx.core.view.ViewCompat.setOnApplyWindowInsetsListener(root, (view, insets) -> {
            androidx.core.graphics.Insets bars = insets.getInsets(androidx.core.view.WindowInsetsCompat.Type.systemBars()
                    | androidx.core.view.WindowInsetsCompat.Type.displayCutout());
            view.setPadding(pad + bars.left, pad / 2 + bars.top, pad + bars.right, bars.bottom);
            return insets;
        });
        root.setFocusableInTouchMode(true);
        LinearLayout header = new LinearLayout(host);
        header.setGravity(Gravity.CENTER_VERTICAL);
        root.addView(header, -1, -2);
        previous = button("‹", () -> { if (back != null) back.run(); });
        previous.setTextSize(26);
        previous.setContentDescription(host.getString(R.string.altare_back));
        header.addView(previous, dp(48), dp(48));
        heading = label("", 21, WHITE);
        heading.setTypeface(Typeface.DEFAULT_BOLD);
        heading.setSingleLine();
        heading.setEllipsize(TextUtils.TruncateAt.MIDDLE);
        header.addView(heading, new LinearLayout.LayoutParams(0, -2, 1));
        Button close = button("×", dialog::dismiss);
        close.setOnClickListener(v -> dialog.dismiss());
        close.setContentDescription(host.getString(R.string.srv_close));
        close.setTextSize(22);
        header.addView(close, dp(48), dp(48));
        progress = new ProgressBar(host, null, android.R.attr.progressBarStyleHorizontal);
        progress.setIndeterminate(true);
        progress.setIndeterminateTintList(ColorStateList.valueOf(MINT));
        progress.setVisibility(View.INVISIBLE);
        root.addView(progress, -1, dp(6));
        status = label("", 13, MINT);
        root.addView(status);
        scroll = new ScrollView(host);
        body = column();
        scroll.addView(body);
        root.addView(scroll, new LinearLayout.LayoutParams(-1, -2, 1));
        dialog.setContentView(root);
        dialog.setOnKeyListener((d, key, event) -> {
            if (key != android.view.KeyEvent.KEYCODE_BACK || back == null) return false;
            if (event.getAction() == android.view.KeyEvent.ACTION_UP && !busy) back.run();
            return true;
        });
        dialog.setOnDismissListener(d -> {
            cancelRefresh();
            worker.shutdownNow();
            body.removeAllViews();
            api = null;
        });
    }

    public void show() {
        dialog.getWindow().addFlags(WindowManager.LayoutParams.FLAG_SECURE);
        dialog.show();
        dialog.getWindow().setLayout(Math.min(host.getResources().getDisplayMetrics().widthPixels, dp(720)), -1);
        dialog.getWindow().setStatusBarColor(INK);
        dialog.getWindow().setNavigationBarColor(INK);
        dialog.getWindow().clearFlags(WindowManager.LayoutParams.FLAG_ALT_FOCUSABLE_IM);
        dialog.getWindow().setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE);
        login();
        task(store::load, token -> { if (token != null) connect(token, false); });
    }

    private LinearLayout column() {
        LinearLayout layout = new LinearLayout(host);
        layout.setOrientation(LinearLayout.VERTICAL);
        return layout;
    }

    private void page(String title, Runnable parent) {
        cancelRefresh();
        int current = ++generation;
        body.clearFocus();
        body.removeAllViews();
        scroll.scrollTo(0, 0);
        heading.setText(title);
        status.setVisibility(View.GONE);
        back = parent;
        previous.setVisibility(parent == null ? View.GONE : View.VISIBLE);
        body.post(() -> {
            if (generation != current || !motion()) return;
            for (int i = 0; i < Math.min(9, body.getChildCount()); i++) {
                View child = body.getChildAt(i);
                child.setAlpha(0f);
                child.setTranslationY(dp(12));
                child.animate().alpha(1).translationY(0).setDuration(235).setStartDelay(i * 18L)
                        .setInterpolator(new android.view.animation.PathInterpolator(.2f, 0, 0, 1)).start();
            }
        });
    }

    private void cancelRefresh() {
        if (repeat != null) body.removeCallbacks(repeat);
        repeat = null;
    }

    private boolean motion() {
        return Build.VERSION.SDK_INT < 26 || android.animation.ValueAnimator.areAnimatorsEnabled();
    }

    private int dp(int value) { return Math.round(value * host.getResources().getDisplayMetrics().density); }

    private GradientDrawable surface(int color, int radius) {
        GradientDrawable shape = new GradientDrawable();
        shape.setCornerRadius(dp(radius));
        shape.setColor(color);
        return shape;
    }

    private TextView label(String title, int size, int color) {
        TextView view = new TextView(host);
        view.setText(title);
        view.setTextSize(size);
        view.setTextColor(color);
        view.setPadding(dp(8), dp(6), dp(8), dp(6));
        return view;
    }

    private void section(String title) {
        TextView view = label(title.toUpperCase(Locale.ROOT), 12, MINT);
        view.setTypeface(Typeface.DEFAULT_BOLD);
        view.setLetterSpacing(.09f);
        view.setPadding(dp(6), dp(16), dp(6), dp(6));
        body.addView(view);
    }

    private EditText field(String hint) {
        EditText input = new EditText(host);
        input.setSingleLine();
        input.setHint(hint);
        input.setTextColor(WHITE);
        input.setHintTextColor(SUB);
        input.setTextSize(15);
        input.setMinHeight(dp(50));
        input.setBackground(surface(0xff182231, 15));
        input.setPadding(dp(14), dp(10), dp(14), dp(10));
        input.setSaveEnabled(false);
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(-1, -2);
        params.setMargins(dp(3), dp(4), dp(3), dp(4));
        body.addView(input, params);
        return input;
    }

    private void filter(EditText field, Consumer<String> update) {
        field.addTextChangedListener(new TextWatcher() {
            public void beforeTextChanged(CharSequence s, int a, int b, int c) {}
            public void onTextChanged(CharSequence s, int a, int b, int c) {}
            public void afterTextChanged(Editable s) { update.accept(s.toString().trim().toLowerCase(Locale.ROOT)); }
        });
    }

    private TextView text(String value) {
        TextView label = label(value, 14, SUB);
        body.addView(label);
        return label;
    }

    private Button button(String label, Runnable click) {
        Button button = new Button(host);
        button.setBackgroundTintList(null);
        button.setStateListAnimator(null);
        button.setMinWidth(0);
        button.setMinimumWidth(0);
        button.setMinHeight(dp(48));
        button.setPadding(dp(9), dp(8), dp(9), dp(8));
        button.setTextSize(14);
        tone(button, CARD, WHITE);
        if (motion()) Fluid.pressButtons(button);
        button.setSingleLine(false);
        button.setAllCaps(false);
        button.setText(label);
        button.setOnClickListener(v -> { if (!busy) click.run(); });
        return button;
    }

    private Button tone(Button button, int color, int foreground) {
        button.setBackground(new RippleDrawable(ColorStateList.valueOf(0x32ffffff), surface(color, 16), null));
        button.setTextColor(new ColorStateList(new int[][]{{-android.R.attr.state_enabled}, {}}, new int[]{0xff8292a6, foreground}));
        return button;
    }

    private Button action(LinearLayout parent, String label, Runnable click) {
        Button button = button(label, click);
        boolean full = parent.getOrientation() == LinearLayout.VERTICAL;
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(full ? -1 : 0, -2, full ? 0 : 1);
        params.setMargins(dp(3), dp(3), dp(3), dp(3));
        parent.addView(button, params);
        return button;
    }

    private LinearLayout row() {
        LinearLayout row = new LinearLayout(host);
        body.addView(row, -1, -2);
        return row;
    }

    private void message(int label) {
        status.setText(label);
        status.setVisibility(View.VISIBLE);
    }

    private void confirm(String question, Runnable yes) {
        new AlertDialog.Builder(host).setMessage(question).setNegativeButton(android.R.string.cancel, null)
                .setPositiveButton(android.R.string.ok, (d, which) -> {
                    if (dialog.isShowing() && !busy) yes.run();
                }).show();
    }

    private <T> void task(Callable<T> call, Consumer<T> success) {
        if (busy || !dialog.isShowing()) return;
        busy = true;
        progress.setVisibility(View.VISIBLE);
        status.setVisibility(View.GONE);
        worker.execute(() -> {
            try {
                T value = call.call();
                host.runOnUiThread(() -> {
                    if (host.isDestroyed() || !dialog.isShowing()) return;
                    busy = false;
                    progress.setVisibility(View.INVISIBLE);
                    status.setVisibility(View.GONE);
                    success.accept(value);
                });
            } catch (Exception e) {
                int code = e instanceof AltareApi.Failure failure ? failure.code : 0;
                host.runOnUiThread(() -> {
                    if (host.isDestroyed() || !dialog.isShowing()) return;
                    busy = false;
                    progress.setVisibility(View.INVISIBLE);
                    if (code == 401) login();
                    message(switch (code) {
                        case 401 -> R.string.altare_token;
                        case 403 -> R.string.altare_denied;
                        case 404 -> R.string.altare_missing;
                        case 409, 429 -> R.string.altare_busy;
                        case 413 -> R.string.altare_limit;
                        case 412 -> R.string.srv_exists;
                        default -> R.string.altare_error;
                    });
                });
            }
        });
    }

    private void login() {
        api = null;
        page(host.getString(R.string.altare_menu), null);
        section("Altare API");
        text(host.getString(R.string.altare_help));
        EditText token = field("alt_…");
        token.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_PASSWORD);
        token.setSaveEnabled(false);
        if (Build.VERSION.SDK_INT >= 26) token.setImportantForAutofill(View.IMPORTANT_FOR_AUTOFILL_NO);
        CheckBox remember = new CheckBox(host);
        remember.setTextColor(WHITE);
        remember.setButtonTintList(ColorStateList.valueOf(MINT));
        remember.setText(R.string.altare_remember);
        body.addView(remember);
        text(host.getString(R.string.altare_warning));
        LinearLayout controls = row();
        tone(action(controls, host.getString(R.string.altare_connect), () -> {
            String value = token.getText().toString().trim();
            if (!value.matches("alt_[!-~]+")) { message(R.string.altare_token); return; }
            connect(value, remember.isChecked());
        }), MINT, INK);
        forgetButton(controls);
        section("Minecraft Java");
        EditText address = field("play.example.com:25565");
        action(body, host.getString(R.string.srv_quick), () -> {
            String raw = address.getText().toString().trim();
            String ip = raw.contains(":") ? raw : raw + ":25565";
            if (!validAddress(ip)) { message(R.string.srv_invalid); return; }
            page("Minecraft Java", this::login);
            network(ip);
        });
    }

    private void forgetButton(LinearLayout controls) {
        action(controls, host.getString(R.string.altare_disconnect), () -> {
            store.forget();
            login();
        });
    }

    private void connect(String token, boolean remember) {
        AltareApi client = new AltareApi(token);
        task(() -> {
            JSONArray result = client.connect();
            if (remember) store.save(token);
            return result;
        }, result -> {
            api = client;
            servers = result;
            list();
        });
    }

    private void list() {
        page("Altare • " + api.team, null);
        section("Minecraft   /   " + servers.length());
        android.content.SharedPreferences favorites = host.getSharedPreferences("altare_favorites", 0);
        EditText query = field(host.getString(R.string.srv_search));
        LinearLayout cards = column();
        body.addView(cards);
        if (servers.length() == 0) text(host.getString(R.string.altare_empty));
        for (boolean pinned : new boolean[]{true, false}) for (int i = 0; i < servers.length(); i++) {
            JSONObject item = servers.optJSONObject(i);
            if (item == null || item.isNull("id")) continue;
            String key = item.optString("id");
            if (favorites.getBoolean(key, false) != pinned) continue;
            String label = item.optString("name", item.optString("id"));
            LinearLayout line = new LinearLayout(host);
            line.setGravity(Gravity.CENTER_VERTICAL);
            cards.addView(line, -1, -2);
            line.setTag(label.toLowerCase(Locale.ROOT));
            Button card = action(line, label + "\n" + item.optString("memoryMb", "–") + " MB RAM   ·   " + item.optString("cpuPercent", "–") + "% CPU", () -> {
                selected = item;
                id = key;
                name = label;
                details();
            });
            card.setGravity(Gravity.START | Gravity.CENTER_VERTICAL);
            card.setPadding(dp(18), dp(14), dp(12), dp(14));
            card.setCompoundDrawablesRelativeWithIntrinsicBounds(R.drawable.ic_server_stack, 0, 0, 0);
            card.setCompoundDrawablePadding(dp(14));
            Button star = button(pinned ? "★" : "☆", () -> {
                favorites.edit().putBoolean(key, !pinned).apply();
                list();
            });
            star.setContentDescription(host.getString(R.string.srv_fav) + " " + label);
            star.setTextSize(22);
            line.addView(tone(star, INK, pinned ? 0xffffd781 : SUB), dp(48), dp(52));
        }
        filter(query, value -> {
            for (int i = 0; i < cards.getChildCount(); i++) {
                View card = cards.getChildAt(i);
                card.setVisibility(card.getTag().toString().contains(value) ? View.VISIBLE : View.GONE);
            }
        });
        LinearLayout controls = row();
        action(controls, host.getString(R.string.altare_refresh), () -> task(api::connect, result -> {
            servers = result;
            list();
        }));
        forgetButton(controls);
    }

    private void details() {
        task(() -> api.get(id, "/details"), info -> {
            page(name, this::list);
            JSONObject location = info.optJSONObject("location");
            if (location != null) text(location.optString("name"));
            String ip = info.isNull("ip") ? "" : info.optString("ip");
            if (validAddress(ip)) network(ip);
            section(host.getString(R.string.altare_limits));
            LinearLayout resources = row();
            metric(resources, "RAM", selected.optString("memoryMb", "–") + " MB");
            metric(resources, "CPU", selected.optString("cpuPercent", "–") + "%");
            metric(resources, "Disk", selected.optString("diskMb", "–") + " MB");
            section(host.getString(R.string.srv_actions));
            LinearLayout controls = row();
            for (String signal : new String[]{"start", "restart", "stop"}) {
                String label = Character.toUpperCase(signal.charAt(0)) + signal.substring(1);
                Button control = action(controls, label, () -> confirm(host.getString(R.string.altare_confirm, label, name), () ->
                        task(() -> api.post(id, "/power", new JSONObject().put("signal", signal)), result ->
                                message(result.optBoolean("queued") ? R.string.altare_queued : R.string.altare_sent))));
                if (signal.equals("start")) tone(control, 0xff163e38, MINT);
                if (signal.equals("stop")) tone(control, 0xff44242f, RED);
                control.setEnabled(api.can("power"));
            }
            LinearLayout content = row();
            action(content, host.getString(R.string.altare_logs), this::logs).setEnabled(api.can("files"));
            action(content, host.getString(R.string.altare_files), () -> files("/")).setEnabled(api.can("files"));
            tone(action(content, host.getString(R.string.srv_plugin), this::plugins), 0xff2e3455, BLUE).setEnabled(api.can("files"));
            LinearLayout extra = row();
            action(extra, host.getString(R.string.srv_backup), () -> records(true)).setEnabled(api.can("backups"));
            action(extra, host.getString(R.string.srv_activity), () -> records(false)).setEnabled(api.can("activity"));
            if (!api.can("backups") || !api.can("activity")) text(host.getString(R.string.srv_scopes));
            if (!api.can("files") || !api.can("power")) text(host.getString(R.string.altare_access));
            action(body, host.getString(R.string.altare_refresh), this::details);
        });
    }

    private boolean validAddress(String address) {
        if (!address.matches("(?:[a-zA-Z0-9][a-zA-Z0-9.-]{0,252}|\\[[a-fA-F0-9:]+\\]):[0-9]{1,5}")) return false;
        int port = Integer.parseInt(address.substring(address.lastIndexOf(':') + 1));
        return port > 0 && port <= 65535;
    }

    private void metric(LinearLayout row, String key, String value) {
        TextView card = label(key + "\n" + value, 14, WHITE);
        card.setGravity(Gravity.CENTER);
        card.setBackground(surface(CARD, 16));
        card.setPadding(dp(3), dp(13), dp(3), dp(13));
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(0, -2, 1);
        params.setMargins(dp(3), dp(3), dp(3), dp(3));
        row.addView(card, params);
    }

    private void network(String ip) {
        TextView address = text(ip);
        address.setTypeface(Typeface.MONOSPACE);
        address.setTextColor(WHITE);
        LinearLayout actions = row();
        action(actions, host.getString(R.string.altare_copy), () -> {
            host.getSystemService(ClipboardManager.class).setPrimaryClip(ClipData.newPlainText("Minecraft", ip));
            message(R.string.altare_copied);
        });
        if (host instanceof LauncherActivity launcher) {
            tone(action(actions, host.getString(R.string.altare_join), () -> confirm(host.getString(R.string.altare_join_confirm, ip), () -> {
                dialog.dismiss();
                launcher.launchSelected(ip);
            })), MINT, INK);
        }
        section(host.getString(R.string.srv_overview));
        ArrayList<MinecraftStatus> samples = history.computeIfAbsent(ip, k -> new ArrayList<>());
        TextView state = text("Minecraft Java");
        LinearLayout graphs = row();
        StatusChart online = new StatusChart(host, samples, true, MINT);
        StatusChart latency = new StatusChart(host, samples, false, BLUE);
        for (StatusChart chart : new StatusChart[]{online, latency}) {
            LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(0, dp(104), 1);
            params.setMargins(dp(3), dp(3), dp(3), dp(3));
            chart.setBackground(surface(CARD, 18));
            graphs.addView(chart, params);
        }
        int page = generation;
        Runnable sample = () -> {
            if (!dialog.isShowing() || page != generation || online.loading) return;
            online.loading = true;
            state.setText(R.string.altare_load);
            worker.execute(() -> {
                MinecraftStatus result;
                try { result = MinecraftStatus.fetch(ip); } catch (Exception e) { result = null; }
                MinecraftStatus value = result;
                host.runOnUiThread(() -> {
                    if (!dialog.isShowing() || page != generation) return;
                    online.loading = false;
                    if (samples.size() == 24) samples.remove(0);
                    samples.add(value);
                    state.setTextColor(value == null ? SUB : MINT);
                    state.setText(value == null ? host.getString(R.string.altare_unknown) : "●  Online    " + value.version);
                    online.refresh(motion());
                    latency.refresh(motion());
                });
            });
        };
        action(body, host.getString(R.string.altare_players), sample);
        CheckBox auto = new CheckBox(host);
        auto.setTextColor(SUB);
        auto.setText(R.string.srv_sample);
        auto.setButtonTintList(ColorStateList.valueOf(MINT));
        body.addView(auto);
        auto.setOnCheckedChangeListener((v, enabled) -> {
            cancelRefresh();
            if (!enabled) return;
            repeat = new Runnable() {
                public void run() {
                    if (repeat != this || generation != page || !dialog.isShowing()) return;
                    if (body.hasWindowFocus() && !busy) sample.run();
                    body.postDelayed(this, 15000);
                }
            };
            body.postDelayed(repeat, 15000);
        });
        sample.run();
    }

    private void records(boolean backups) {
        task(() -> api.get(id, backups ? "/backups" : "/activity").getJSONArray("items"), items -> {
            page(host.getString(backups ? R.string.srv_backup : R.string.srv_activity), this::details);
            section(name);
            if (backups) action(body, host.getString(R.string.srv_create_backup), () ->
                    confirm(host.getString(R.string.altare_confirm, host.getString(R.string.srv_create_backup), name), () ->
                            task(() -> api.post(id, "/backups", new JSONObject().put("name", "Mojo " + System.currentTimeMillis())), result -> records(true))));
            action(body, host.getString(R.string.altare_refresh), () -> records(backups));
            if (items.length() == 0) text(host.getString(R.string.srv_empty));
            for (int i = 0; i < Math.min(100, items.length()); i++) {
                JSONObject item = items.optJSONObject(i);
                if (item == null) continue;
                String value = backups ? item.optString("name") + " • " + item.optString("status") + "\n"
                        + android.text.format.Formatter.formatFileSize(host, item.optLong("sizeBytes")) + "   " + item.optString("createdAt")
                        : item.optString("action") + " • " + item.optString("actorUsername") + "\n" + item.optString("occurredAt");
                text(value).setBackground(surface(CARD, 14));
                body.addView(new View(host), -1, dp(5));
            }
        });
    }

    private String read(String path) throws Exception {
        return api.get(id, "/files/contents?path=" + Uri.encode(path)).getString("content");
    }

    private void logs() {
        task(() -> read("/logs/latest.log"), log -> {
            page(name + " • latest.log", this::details);
            section(host.getString(R.string.srv_log_tail));
            EditText search = field(host.getString(R.string.srv_search));
            LinearLayout controls = row();
            for (String tag : new String[]{"WARN", "ERROR"}) action(controls, tag, () -> search.setText(tag));
            action(controls, host.getString(R.string.altare_refresh), this::logs);
            String tail = log.substring(Math.max(0, log.length() - 24000));
            TextView output = text(tail);
            output.setTypeface(Typeface.MONOSPACE);
            output.setTextSize(12);
            output.setTextIsSelectable(true);
            action(body, host.getString(R.string.altare_refresh), this::logs);
            output.setBackground(surface(0xff090e16, 14));
            filter(search, value -> {
                StringBuilder found = new StringBuilder();
                for (String line : tail.split("\n")) if (line.toLowerCase(Locale.ROOT).contains(value)) found.append(line).append('\n');
                output.setText(found.length() == 0 ? host.getString(R.string.srv_empty) : found.toString());
            });
        });
    }

    private JSONArray directory(String path) throws Exception {
        return api.get(id, "/files?path=" + Uri.encode(path)).getJSONArray("items");
    }

    private static String child(String folder, String leaf) { return (folder.equals("/") ? "/" : folder + "/") + leaf; }

    private static boolean validLeaf(String value) {
        return !value.isEmpty() && !value.equals(".") && !value.equals("..") && !value.matches("(?s).*[\\p{Cntrl}/\\\\].*");
    }

    private void requireNew(String path) throws Exception {
        int split = path.lastIndexOf('/');
        JSONArray items = directory(path.substring(0, Math.max(1, split)));
        String leaf = path.substring(split + 1);
        for (int i = 0; i < items.length(); i++) {
            if (leaf.equalsIgnoreCase(items.getJSONObject(i).getString("name"))) throw new AltareApi.Failure(412);
        }
    }

    private void files(String path) {
        task(() -> directory(path), items -> {
            String parent = path.substring(0, Math.max(1, path.lastIndexOf('/')));
            page(name + " • " + path, path.equals("/") ? this::details : () -> files(parent));
            LinearLayout controls = row();
            action(controls, host.getString(R.string.srv_new_file), () -> change(path, null, false));
            action(controls, host.getString(R.string.srv_new_folder), () -> change(path, null, true));
            action(controls, host.getString(R.string.altare_refresh), () -> files(path));
            browser(path, items, false);
        });
    }

    private void browser(String path, JSONArray items, boolean plugins) {
        ArrayList<JSONObject> entries = new ArrayList<>();
        for (int i = 0; i < items.length(); i++) {
            JSONObject entry = items.optJSONObject(i);
            if (entry == null || entry.optBoolean("isSymlink") || !validLeaf(entry.optString("name"))) continue;
            if (plugins && !entry.optBoolean("isFile")) continue;
            if (plugins && !entry.optString("name").matches("(?i).+\\.jar(\\.disabled)?")) continue;
            entries.add(entry);
        }
        EditText query = field(host.getString(R.string.srv_search) + "  •  " + entries.size());
        CheckBox size = new CheckBox(host);
        size.setText(R.string.srv_sort);
        size.setTextColor(SUB);
        size.setButtonTintList(ColorStateList.valueOf(MINT));
        body.addView(size);
        LinearLayout rows = column();
        body.addView(rows, -1, -2);
        class Listing {
            int limit = 40;
            void render() {
                rows.removeAllViews();
                String needle = query.getText().toString().trim().toLowerCase(Locale.ROOT);
                int count = 0;
                for (JSONObject entry : entries) {
                    String leaf = entry.optString("name");
                    if (!leaf.toLowerCase(Locale.ROOT).contains(needle)) continue;
                    if (++count > limit) {
                        action(rows, host.getString(R.string.srv_more), () -> { limit += 40; render(); });
                        break;
                    }
                    String full = child(path, leaf);
                    boolean file = entry.optBoolean("isFile");
                    LinearLayout line = new LinearLayout(host);
                    line.setGravity(Gravity.CENTER_VERTICAL);
                    rows.addView(line, -1, -2);
                    Runnable options = () -> fileOptions(path, full, file, plugins);
                    String info = file ? android.text.format.Formatter.formatFileSize(host, entry.optLong("size")) : "Folder";
                    String modified = entry.optString("modifiedAt", "");
                    if (modified.length() >= 10) info += "   ·   " + modified.substring(0, 10);
                    Button open = action(line, leaf + "\n" + info, () -> {
                        if (!file) files(full);
                        else if (plugins) options.run();
                        else if (entry.optLong("size") > 131072 || !leaf.matches("(?i).+\\.(txt|properties|json|yml|yaml|toml|cfg|conf|ini|xml|mcmeta|md)"))
                            message(R.string.altare_text);
                        else edit(path, full);
                    });
                    open.setGravity(Gravity.START | Gravity.CENTER_VERTICAL);
                    open.setTextColor(!file ? BLUE : plugins && leaf.endsWith(".jar") ? MINT : WHITE);
                    if (!file) {
                        open.setCompoundDrawablesRelativeWithIntrinsicBounds(R.drawable.ic_px_folder, 0, 0, 0);
                        open.setCompoundDrawablePadding(dp(12));
                    }
                    Button menu = button("•••", options);
                    menu.setContentDescription(host.getString(R.string.srv_actions) + " " + leaf);
                    line.addView(menu, dp(50), dp(48));
                }
                if (count == 0) rows.addView(label(host.getString(R.string.srv_empty), 14, SUB));
            }
            void sort() {
                entries.sort((a,b) -> {
                    int order = Boolean.compare(a.optBoolean("isFile"), b.optBoolean("isFile"));
                    if (order == 0 && size.isChecked()) order = Long.compare(b.optLong("size"), a.optLong("size"));
                    return order != 0 ? order : a.optString("name").compareToIgnoreCase(b.optString("name"));
                });
                render();
            }
        }
        Listing listing = new Listing();
        listing.sort();
        size.setOnCheckedChangeListener((v, checked) -> listing.sort());
        filter(query, value -> { listing.limit = 40; listing.render(); });
    }

    private void fileOptions(String folder, String path, boolean file, boolean plugin) {
        Runnable reload = plugin ? this::plugins : () -> files(folder);
        page(host.getString(R.string.srv_actions), reload);
        section(name);
        text(path).setTextIsSelectable(true);
        if (plugin) {
            boolean disabled = path.toLowerCase(Locale.ROOT).endsWith(".disabled");
            String target = disabled ? path.substring(0, path.length() - 9) : path + ".disabled";
            String title = host.getString(disabled ? R.string.srv_enable : R.string.srv_disable);
            text(host.getString(R.string.srv_plugin_tip));
            action(body, title, () -> confirm(title + " " + path + "?", () -> move(path, target, reload)));
        }
        action(body, host.getString(R.string.srv_move), () -> change(folder, path, !file));
        if (file && !plugin) action(body, host.getString(R.string.srv_copy), () ->
                task(() -> api.post(id, "/files/copy", new JSONObject().put("location", path)), ignored -> reload.run()));
        tone(action(body, host.getString(R.string.srv_delete), () -> confirm(host.getString(R.string.srv_delete_confirm, path, name), () ->
                task(() -> api.post(id, "/files/delete", new JSONObject().put("paths", new JSONArray().put(path))), ignored -> reload.run()))), 0xff44242f, RED);
    }

    private void move(String path, String target, Runnable reload) {
        task(() -> {
            requireNew(target);
            return api.post(id, "/files/rename", new JSONObject().put("from", path).put("to", target));
        }, result -> reload.run());
    }

    private void change(String folder, String source, boolean directory) {
        page(host.getString(source != null ? R.string.srv_move : directory ? R.string.srv_new_folder : R.string.srv_new_file), () -> files(folder));
        text(source == null ? folder : source);
        EditText input = field(source != null ? "/folder/file.txt" : directory ? "folder" : "file.txt");
        if (source != null) input.setText(source);
        EditText contents = source != null || directory ? null : field("…");
        if (contents != null) { contents.setSingleLine(false); contents.setMinLines(4); }
        tone(action(body, host.getString(R.string.global_save), () -> {
            String value = input.getText().toString().trim();
            if (source != null) {
                if (!value.startsWith("/") || value.startsWith(source + "/") || value.equals(source)) { message(R.string.srv_invalid); return; }
                for (String part : value.substring(1).split("/", -1)) if (!validLeaf(part)) { message(R.string.srv_invalid); return; }
                confirm(source + "\n→ " + value + "?", () -> move(source, value, () -> files(folder)));
                return;
            }
            if (!validLeaf(value)) { message(R.string.srv_invalid); return; }
            String target = child(folder, value);
            String content = contents == null ? "" : contents.getText().toString();
            task(() -> {
                requireNew(target);
                if (directory) return api.post(id, "/files/directories", new JSONObject().put("path", folder).put("name", value));
                return api.post(id, "/files/write", new JSONObject().put("path", target).put("content", content));
            }, ignored -> files(folder));
        }), MINT, INK);
    }

    private void plugins() {
        page(host.getString(R.string.srv_plugin), this::details);
        section(name + "  /  Modrinth");
        EditText query = field("LuckPerms, WorldEdit…");
        EditText version = field(host.getString(R.string.srv_version));
        LinearLayout buttons = row();
        tone(action(buttons, host.getString(R.string.srv_search), () -> searchPlugins(query.getText().toString().trim(), version.getText().toString().trim())), MINT, INK);
        action(buttons, "/plugins", () -> files("/plugins"));
        section(host.getString(R.string.srv_collection));
        text(host.getString(R.string.srv_plugin_tip));
        action(body, host.getString(R.string.altare_refresh), this::plugins);
        task(() -> directory("/plugins"), items -> browser("/plugins", items, true));
    }

    private void searchPlugins(String query, String version) {
        String facets = "[[\"project_type:plugin\"],[\"categories:paper\",\"categories:spigot\",\"categories:bukkit\",\"categories:purpur\"]]";
        task(() -> new JSONObject(AltareApi.catalog("search?limit=20&query=" + Uri.encode(query) + "&facets=" + Uri.encode(facets))).getJSONArray("hits"), results -> {
            page("Modrinth  /  " + query, this::plugins);
            if (results.length() == 0) text(host.getString(R.string.srv_empty));
            for (int i = 0; i < results.length(); i++) {
                JSONObject hit = results.optJSONObject(i);
                if (hit == null) continue;
                String title = hit.optString("title") + "   ·   " + hit.optString("author");
                Button item = action(body, title + "\n" + hit.optString("description"), () -> versions(hit, query, version));
                item.setGravity(Gravity.START | Gravity.CENTER_VERTICAL);
                item.setMaxLines(4);
                item.setEllipsize(TextUtils.TruncateAt.END);
            }
        });
    }

    private void versions(JSONObject hit, String query, String version) {
        String loaders = Uri.encode("[\"paper\",\"spigot\",\"bukkit\",\"purpur\"]");
        String game = version.isEmpty() ? "" : "&game_versions=" + Uri.encode(new JSONArray().put(version).toString());
        task(() -> new JSONArray(AltareApi.catalog("project/" + Uri.encode(hit.getString("project_id")) + "/version?loaders=" + loaders + game)), releases -> {
            page(hit.optString("title"), () -> searchPlugins(query, version));
            section("Modrinth   /   " + hit.optString("author"));
            text(host.getString(R.string.srv_plugin_tip));
            int shown = 0;
            for (int i = 0; i < releases.length() && shown < 35; i++) {
                JSONObject release = releases.optJSONObject(i);
                if (release == null || release.optJSONArray("files") == null) continue;
                JSONArray files = release.optJSONArray("files");
                for (int j = 0; j < files.length(); j++) {
                    JSONObject jar = files.optJSONObject(j);
                    if (jar == null || !jar.optBoolean("primary")) continue;
                    String filename = jar.optString("filename");
                    String url = jar.optString("url");
                    if (!validLeaf(filename) || !filename.endsWith(".jar") || !url.startsWith("https://cdn.modrinth.com/data/")) continue;
                    String games = version.isEmpty() ? release.optString("game_versions").replace("\"", "") : version;
                    if (games.length() > 85) games = games.substring(0, 85) + "…";
                    String label = release.optString("version_number") + "   ·   " + release.optString("version_type")
                            + "\n" + release.optString("loaders").replace("\"", "") + "\nMC " + games;
                    action(body, label, () -> confirm(host.getString(R.string.srv_install, filename, name), () -> task(() -> {
                        requireNew("/plugins/" + filename);
                        return api.post(id, "/files/pull", new JSONObject().put("url", url).put("directory", "/plugins")
                                .put("filename", filename).put("overwrite", false));
                    }, ignored -> {
                        plugins();
                        Toast.makeText(host, R.string.srv_pending, Toast.LENGTH_LONG).show();
                    })));
                    shown++;
                }
            }
            if (shown == 0) text(host.getString(R.string.srv_empty));
        });
    }

    private void edit(String folder, String path) {
        task(() -> read(path), original -> {
            if (original.length() > 131072 || original.contains("\u0000") || original.contains("\uFFFD")) {
                message(R.string.altare_text);
                return;
            }
            page(path, () -> files(folder));
            EditText editor = field("…");
            editor.setSingleLine(false);
            editor.setMinLines(4);
            editor.setTypeface(Typeface.MONOSPACE);
            editor.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_MULTI_LINE | InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS);
            editor.setSaveEnabled(false);
            editor.setText(original);
            action(body, host.getString(R.string.global_save), () -> {
                String value = editor.getText().toString();
                if (value.equals(original)) return;
                confirm(host.getString(R.string.altare_overwrite, path, name), () -> task(() -> {
                    if (!read(path).equals(original)) return false;
                    api.post(id, "/files/write", new JSONObject().put("path", path).put("content", value));
                    return true;
                }, saved -> {
                    if (!saved) { message(R.string.altare_changed); return; }
                    Toast.makeText(host, R.string.altare_saved, Toast.LENGTH_SHORT).show();
                    files(folder);
                }));
            });
        });
    }
}
