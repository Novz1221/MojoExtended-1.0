package git.artdeell.mojo.altare;

import android.app.Activity;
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
    private final AlertDialog dialog;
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
        LinearLayout root = column();
        int pad = Math.round(host.getResources().getDisplayMetrics().density * 18);
        root.setPadding(pad, pad / 2, pad, 0);
        status = new TextView(host);
        root.addView(status);
        scroll = new ScrollView(host);
        body = column();
        scroll.addView(body);
        root.addView(scroll, new LinearLayout.LayoutParams(-1, -2, 1));
        dialog = new AlertDialog.Builder(host).setTitle(R.string.altare_menu).setView(root)
                .setNegativeButton(android.R.string.cancel, null).setNeutralButton(R.string.altare_back, null).create();
        dialog.setOnDismissListener(d -> {
            worker.shutdownNow();
            body.removeAllViews();
            api = null;
        });
    }

    public void show() {
        dialog.getWindow().addFlags(WindowManager.LayoutParams.FLAG_SECURE);
        dialog.show();
        dialog.getWindow().setLayout(Math.min(host.getResources().getDisplayMetrics().widthPixels,
                (int) (600 * host.getResources().getDisplayMetrics().density)), -1);
        dialog.getWindow().clearFlags(WindowManager.LayoutParams.FLAG_ALT_FOCUSABLE_IM);
        dialog.getWindow().setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE);
        dialog.getButton(AlertDialog.BUTTON_NEUTRAL).setOnClickListener(v -> {
            if (!busy && back != null) back.run();
        });
        login();
        task(store::load, token -> { if (token != null) connect(token, false); });
    }

    private LinearLayout column() {
        LinearLayout layout = new LinearLayout(host);
        layout.setOrientation(LinearLayout.VERTICAL);
        return layout;
    }

    private void page(String title, Runnable parent) {
        body.removeAllViews();
        scroll.scrollTo(0, 0);
        dialog.setTitle(title);
        status.setVisibility(View.GONE);
        back = parent;
        dialog.getButton(AlertDialog.BUTTON_NEUTRAL).setVisibility(parent == null ? View.GONE : View.VISIBLE);
    }

    private TextView text(String value) {
        TextView label = new TextView(host);
        label.setText(value);
        label.setPadding(0, 8, 0, 8);
        body.addView(label);
        return label;
    }

    private Button action(LinearLayout parent, String label, Runnable click) {
        Button button = new Button(host);
        button.setAllCaps(false);
        button.setText(label);
        button.setOnClickListener(v -> { if (!busy) click.run(); });
        if (parent == body) parent.addView(button, -1, -2);
        else parent.addView(button, new LinearLayout.LayoutParams(0, -2, 1));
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
        message(R.string.altare_load);
        worker.execute(() -> {
            try {
                T value = call.call();
                host.runOnUiThread(() -> {
                    if (host.isDestroyed() || !dialog.isShowing()) return;
                    busy = false;
                    status.setVisibility(View.GONE);
                    success.accept(value);
                });
            } catch (Exception e) {
                int code = e instanceof AltareApi.Failure failure ? failure.code : 0;
                host.runOnUiThread(() -> {
                    if (host.isDestroyed() || !dialog.isShowing()) return;
                    busy = false;
                    if (code == 401) login();
                    message(switch (code) {
                        case 401 -> R.string.altare_token;
                        case 403 -> R.string.altare_denied;
                        case 404 -> R.string.altare_missing;
                        case 409, 429 -> R.string.altare_busy;
                        case 413 -> R.string.altare_limit;
                        default -> R.string.altare_error;
                    });
                });
            }
        });
    }

    private void login() {
        api = null;
        page(host.getString(R.string.altare_menu), null);
        text(host.getString(R.string.altare_help));
        EditText token = new EditText(host);
        token.setHint("alt_…");
        token.setSingleLine();
        token.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_PASSWORD);
        token.setSaveEnabled(false);
        if (Build.VERSION.SDK_INT >= 26) token.setImportantForAutofill(View.IMPORTANT_FOR_AUTOFILL_NO);
        body.addView(token);
        CheckBox remember = new CheckBox(host);
        remember.setText(R.string.altare_remember);
        body.addView(remember);
        text(host.getString(R.string.altare_warning));
        LinearLayout controls = row();
        action(controls, host.getString(R.string.altare_connect), () -> {
            String value = token.getText().toString().trim();
            if (!value.matches("alt_[!-~]+")) { message(R.string.altare_token); return; }
            connect(value, remember.isChecked());
        });
        forgetButton(controls);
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
        if (servers.length() == 0) text(host.getString(R.string.altare_empty));
        for (int i = 0; i < servers.length(); i++) {
            JSONObject item = servers.optJSONObject(i);
            if (item == null || item.isNull("id")) continue;
            String label = item.optString("name", item.optString("id"));
            action(body, label, () -> {
                selected = item;
                id = item.optString("id");
                name = label;
                details();
            });
        }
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
            text(host.getString(R.string.altare_limits) + "  •  RAM " + selected.optString("memoryMb", "–")
                    + " MB   CPU " + selected.optString("cpuPercent", "–") + "%   Disk " + selected.optString("diskMb", "–") + " MB");
            String ip = info.isNull("ip") ? "" : info.optString("ip");
            if (!ip.isEmpty()) {
                text(ip).setTypeface(Typeface.MONOSPACE);
                LinearLayout network = row();
                action(network, host.getString(R.string.altare_copy), () -> {
                    host.getSystemService(ClipboardManager.class).setPrimaryClip(ClipData.newPlainText(name, ip));
                    message(R.string.altare_copied);
                });
                if (ip.matches("(?:[a-zA-Z0-9][a-zA-Z0-9.-]{0,252}|\\[[a-fA-F0-9:]+\\]):[0-9]{1,5}")) {
                    action(network, host.getString(R.string.altare_players), () -> task(() -> {
                        try { return MinecraftStatus.players(ip); }
                        catch (Exception e) { return null; }
                    }, players -> {
                        if (players == null) message(R.string.altare_unknown);
                        else {
                            status.setText("Online • " + players);
                            status.setVisibility(View.VISIBLE);
                        }
                    }));
                    if (host instanceof LauncherActivity launcher) {
                        action(network, host.getString(R.string.altare_join), () -> confirm(host.getString(R.string.altare_join_confirm, ip), () -> {
                            dialog.dismiss();
                            launcher.launchSelected(ip);
                        }));
                    }
                }
            }
            LinearLayout controls = row();
            for (String signal : new String[]{"start", "restart", "stop"}) {
                String label = Character.toUpperCase(signal.charAt(0)) + signal.substring(1);
                action(controls, label, () -> confirm(host.getString(R.string.altare_confirm, label, name), () ->
                        task(() -> api.post(id, "/power", new JSONObject().put("signal", signal)), result ->
                                message(result.optBoolean("queued") ? R.string.altare_queued : R.string.altare_sent))))
                        .setEnabled(api.can("power"));
            }
            LinearLayout content = row();
            action(content, host.getString(R.string.altare_logs), this::logs).setEnabled(api.can("files"));
            action(content, host.getString(R.string.altare_files), () -> files("/")).setEnabled(api.can("files"));
            if (!api.can("files") || !api.can("power")) text(host.getString(R.string.altare_access));
            action(body, host.getString(R.string.altare_refresh), this::details);
        });
    }

    private String read(String path) throws Exception {
        return api.get(id, "/files/contents?path=" + Uri.encode(path)).getString("content");
    }

    private void logs() {
        task(() -> read("/logs/latest.log"), log -> {
            page(name + " • latest.log", this::details);
            action(body, host.getString(R.string.altare_refresh), this::logs);
            TextView output = text(log.substring(Math.max(0, log.length() - 24000)));
            output.setTypeface(Typeface.MONOSPACE);
            output.setTextSize(12);
            output.setTextIsSelectable(true);
            action(body, host.getString(R.string.altare_refresh), this::logs);
            scroll.post(() -> scroll.fullScroll(View.FOCUS_DOWN));
        });
    }

    private void files(String path) {
        task(() -> api.get(id, "/files?path=" + Uri.encode(path)).getJSONArray("items"), items -> {
            String parent = path.substring(0, Math.max(1, path.lastIndexOf('/')));
            page(name + " • " + path, path.equals("/") ? this::details : () -> files(parent));
            action(body, host.getString(R.string.altare_refresh), () -> files(path));
            for (int i = 0; i < items.length(); i++) {
                JSONObject entry = items.optJSONObject(i);
                if (entry == null || entry.optBoolean("isSymlink")) continue;
                String leaf = entry.optString("name");
                if (leaf.isEmpty() || leaf.contains("/") || leaf.equals(".") || leaf.equals("..")) continue;
                String full = (path.equals("/") ? "/" : path + "/") + leaf;
                boolean file = entry.optBoolean("isFile");
                action(body, file ? leaf : leaf + "/", () -> {
                    if (!file) files(full);
                    else if (entry.optLong("size") > 131072 || !leaf.matches("(?i).+\\.(txt|properties|json|yml|yaml|toml|cfg|conf|ini|xml|mcmeta|md)"))
                        message(R.string.altare_text);
                    else edit(path, full);
                }).setGravity(android.view.Gravity.START | android.view.Gravity.CENTER_VERTICAL);
            }
        });
    }

    private void edit(String folder, String path) {
        task(() -> read(path), original -> {
            if (original.length() > 131072 || original.contains("\u0000") || original.contains("\uFFFD")) {
                message(R.string.altare_text);
                return;
            }
            page(path, () -> files(folder));
            EditText editor = new EditText(host);
            editor.setTypeface(Typeface.MONOSPACE);
            editor.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_MULTI_LINE | InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS);
            editor.setSaveEnabled(false);
            editor.setText(original);
            body.addView(editor);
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
