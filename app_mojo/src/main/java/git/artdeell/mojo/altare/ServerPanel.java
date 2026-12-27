package git.artdeell.mojo.altare;

import android.app.Activity;
import android.app.Dialog;
import android.content.res.ColorStateList;
import android.graphics.drawable.*;
import android.text.*;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.Window;
import android.view.animation.PathInterpolator;
import java.io.IOException;
import java.util.*;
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
import git.artdeell.mojo.utils.Fluid;
import git.artdeell.mojo.contentbrowser.ImageLoader;
import git.artdeell.mojo.R;

/** Native dialog shared by the launcher and the in-game drawer. */
public final class ServerPanel {
    private final Activity host;
    private final TokenStore store;
    private final androidx.activity.result.ActivityResultLauncher<String> uploadPicker;
    private final String uploadKey = "altare_upload_" + System.nanoTime();
    private String uploadFolder;
    private final ExecutorService worker = Executors.newSingleThreadExecutor();
    private final Dialog dialog;
    private final TextView heading;
    private final Button previous;
    private final ProgressBar progress;
    // Material 3 Expressive palette adapted from the reference artwork.
    private static final int BACKGROUND = 0xff160e19, CARD = 0xff34143f, ACCENT = 0xffd498ff,
            TEXT = 0xffffebff, SUB = 0xffd7bedb, BLUE = 0xffedbfff, RED = 0xff51051c,
            CORAL = 0xffff9fa6, RAIL = 0xff290d32, SELECTED = 0xff632979;
    private final LinearLayout navigation, main, workspace;
    private final ScrollView sidebar;
    private final HorizontalScrollView tabs;
    private boolean wide;
    private int active;
    private int generation;
    private final Map<String, ArrayList<MinecraftStatus>> history = new HashMap<>();
    private Runnable repeat;
    private final LinearLayout body;
    private final ScrollView scroll;
    private FrameLayout overlayPreview;
    private final TextView status;
    private AltareApi api;
    private JSONArray servers;
    private JSONObject selected;
    private String id, name;
    private String serverAddress = "";
    private boolean monitoring;
    private final ExecutorService checks = Executors.newFixedThreadPool(3);
    private volatile int checkPage;
    private String pluginQuery = "", pluginVersion = "";
    private Runnable back;
    private boolean busy;
    private int originalOrientation;

    public ServerPanel(Activity activity) {
        host = activity;
        store = new TokenStore(host);
        dialog = new Dialog(host, android.R.style.Theme_Material_NoActionBar);
        dialog.requestWindowFeature(Window.FEATURE_NO_TITLE);
        LinearLayout root = new LinearLayout(host);
        root.setBackgroundColor(BACKGROUND);
        sidebar = new ScrollView(host);
        sidebar.setBackground(surface(RAIL, 28));
        navigation = column();
        tabs = new HorizontalScrollView(host);
        tabs.setHorizontalScrollBarEnabled(false);
        tabs.setBackground(surface(CARD, 32));
        tabs.setClipToOutline(true);
        main = column();
        root.addView(sidebar, 0, -1);
        root.addView(main, new LinearLayout.LayoutParams(0, -1, 1));
        androidx.core.view.WindowCompat.setDecorFitsSystemWindows(dialog.getWindow(), false);
        androidx.core.view.ViewCompat.setOnApplyWindowInsetsListener(root, (view, insets) -> {
            androidx.core.graphics.Insets bars = insets.getInsets(androidx.core.view.WindowInsetsCompat.Type.systemBars()
                    | androidx.core.view.WindowInsetsCompat.Type.displayCutout() | androidx.core.view.WindowInsetsCompat.Type.ime());
            view.setPadding(bars.left, bars.top, bars.right, bars.bottom);
            return insets;
        });
        root.setFocusableInTouchMode(true);
        LinearLayout header = new LinearLayout(host);
        header.setGravity(Gravity.CENTER_VERTICAL);
        main.addView(header, -1, -2);
        previous = button("‹", () -> { if (back != null) back.run(); });
        previous.setTextSize(26);
        previous.setContentDescription(host.getString(R.string.altare_back));
        header.addView(previous, dp(48), dp(48));
        heading = label("", 22, TEXT);
        heading.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        heading.setSingleLine();
        heading.setEllipsize(TextUtils.TruncateAt.MIDDLE);
        header.addView(heading, new LinearLayout.LayoutParams(0, -2, 1));
        Button close = button("×", dialog::dismiss);
        tone(close, CORAL, RED);
        close.setOnClickListener(v -> dialog.dismiss());
        close.setContentDescription(host.getString(R.string.srv_close));
        close.setTextSize(22);
        header.addView(close, dp(48), dp(48));
        progress = new ProgressBar(host, null, android.R.attr.progressBarStyleHorizontal);
        progress.setIndeterminate(true);
        progress.setIndeterminateTintList(ColorStateList.valueOf(ACCENT));
        progress.setVisibility(View.INVISIBLE);
        main.addView(progress, -1, dp(3));
        status = label("", 14, BLUE);
        main.addView(status);
        scroll = new ScrollView(host);
        scroll.setFillViewport(true);
        workspace = column();
        main.addView(workspace, new LinearLayout.LayoutParams(-1, 0, 1));
        body = column();
        scroll.addView(body);
        body.setPadding(0, dp(4), 0, dp(12));
        workspace.addView(scroll, new LinearLayout.LayoutParams(-1, 0, 1));
        main.addView(tabs, -1, -2);
        root.addOnLayoutChangeListener((v, l, t, r, b, ol, ot, or, ob) -> v.post(this::syncLayout));
        // Panels open after STARTED. Register directly and release the launcher on dismiss.
        uploadPicker = ((androidx.activity.ComponentActivity) host).getActivityResultRegistry().register(
                uploadKey,
                new androidx.activity.result.contract.ActivityResultContracts.GetContent(), uri -> {
                    String folder = uploadFolder;
                    uploadFolder = null;
                    if (uri != null && folder != null && dialog.isShowing()) upload(folder, uri);
                });
        dialog.setContentView(root);
        dialog.setOnKeyListener((d, key, event) -> {
            if (key != android.view.KeyEvent.KEYCODE_BACK || back == null) return false;
            if (event.getAction() == android.view.KeyEvent.ACTION_UP && !busy) back.run();
            return true;
        });
        dialog.setOnDismissListener(d -> {
            uploadPicker.unregister();
            if (host instanceof git.artdeell.mojo.game.GameActivity && !host.isFinishing() && !host.isDestroyed())
                host.setRequestedOrientation(originalOrientation);
            cancelRefresh();
            worker.shutdownNow();
            checks.shutdownNow();
            body.removeAllViews();
            api = null;
            if (host instanceof git.artdeell.mojo.game.GameActivity game) game.clearServerPanel();
        });
    }

    public void show() {
        originalOrientation = host.getRequestedOrientation();
        // Follow the device orientation sensor (portrait and landscape) while this panel is open.
        host.setRequestedOrientation(android.content.pm.ActivityInfo.SCREEN_ORIENTATION_FULL_SENSOR);
        dialog.show();
        dialog.getWindow().setLayout(-1, -1);
        dialog.getWindow().setStatusBarColor(BACKGROUND);
        dialog.getWindow().setNavigationBarColor(BACKGROUND);
        androidx.core.view.WindowInsetsControllerCompat controller = androidx.core.view.WindowCompat.getInsetsController(
                dialog.getWindow(), dialog.getWindow().getDecorView());
        if (controller != null) {
            controller.setAppearanceLightStatusBars(false);
            controller.setAppearanceLightNavigationBars(false);
        }
        dialog.getWindow().clearFlags(WindowManager.LayoutParams.FLAG_ALT_FOCUSABLE_IM);
        dialog.getWindow().setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE);
        syncLayout();
        View decor = dialog.getWindow().getDecorView();
        dialog.getWindow().getDecorView().setAlpha(0f);
        dialog.getWindow().getDecorView().setScaleX(.96f);
        dialog.getWindow().getDecorView().setScaleY(.96f);
        dialog.getWindow().getDecorView().animate().alpha(1f).scaleX(1f).scaleY(1f).setDuration(320)
                .setInterpolator(Fluid.expressive()).start();
        login();
        task(store::load, token -> { if (token != null) connect(token, false); });
    }

    /** Respond to rotation without recreating the dialog or losing form state. */
    public void onConfigurationChanged() {
        if (dialog.isShowing()) syncLayout();
    }

    private void syncLayout() {
        if (!dialog.isShowing()) return;
        View decor = dialog.getWindow().getDecorView();
        int w = decor.getWidth(), h = decor.getHeight();
        if (w <= 0 || h <= 0) return;
        View root = dialog.findViewById(android.R.id.content);
        int insets = root == null ? 0 : root.getPaddingLeft() + root.getPaddingRight();
        int available = w - insets;
        boolean landscape = available >= dp(520) && w > h;
        int rail = landscape ? Math.max(dp(152), Math.min(dp(208), available / 5)) : 0;
        LinearLayout.LayoutParams railParams = (LinearLayout.LayoutParams) sidebar.getLayoutParams();
        if (railParams.width != rail) {
            railParams.width = rail;
            sidebar.requestLayout();
        }
        int gutter = Math.max(dp(12), (available - rail - dp(960)) / 2);
        main.setPadding(gutter, dp(4), gutter, dp(4));
        boolean rebuild = landscape != wide || navigation.getParent() == null;
        wide = landscape;
        if (rebuild) rebuildNavigation();
        layoutWorkspace(available - rail - 2 * gutter, h);
    }

    private void layoutWorkspace(int width, int height) {
        LinearLayout.LayoutParams content = (LinearLayout.LayoutParams) scroll.getLayoutParams();
        if (wide && overlayPreview != null) {
            workspace.setOrientation(LinearLayout.HORIZONTAL);
            content.width = 0;
            content.height = -1;
            content.weight = 1;
            LinearLayout.LayoutParams pane = (LinearLayout.LayoutParams) overlayPreview.getLayoutParams();
            pane.width = Math.max(dp(220), Math.min(dp(360), width * 38 / 100));
            pane.height = -1;
            pane.setMarginEnd(dp(12));
            pane.bottomMargin = 0;
        } else {
            workspace.setOrientation(LinearLayout.VERTICAL);
            content.width = -1;
            content.height = 0;
            content.weight = 1;
            if (overlayPreview != null) {
                LinearLayout.LayoutParams pane = (LinearLayout.LayoutParams) overlayPreview.getLayoutParams();
                pane.width = -1;
                pane.height = Math.max(dp(128), Math.min(dp(196), height * 28 / 100));
                pane.setMarginEnd(0);
                pane.bottomMargin = dp(6);
            }
        }
        workspace.requestLayout();
    }

    private LinearLayout column() {
        LinearLayout layout = new LinearLayout(host);
        layout.setOrientation(LinearLayout.VERTICAL);
        return layout;
    }

    private void rebuildNavigation() {
        navigation.removeAllViews();
        sidebar.removeAllViews();
        tabs.removeAllViews();
        boolean server = monitoring ? active != 0 : api != null && selected != null;
        sidebar.setVisibility(wide ? View.VISIBLE : View.GONE);
        tabs.setVisibility(!wide && server ? View.VISIBLE : View.GONE);
        navigation.setOrientation(wide ? LinearLayout.VERTICAL : LinearLayout.HORIZONTAL);
        navigation.setPadding(dp(6), wide ? dp(12) : dp(5), dp(6), dp(5));
        if (wide) {
            sidebar.addView(navigation, -1, -2);
            TextView logo = label("Mojo", 20, TEXT);
            logo.setTypeface(Typeface.DEFAULT_BOLD);
            logo.setCompoundDrawablesRelativeWithIntrinsicBounds(R.drawable.ic_altare_bloom, 0, 0, 0);
            androidx.core.widget.TextViewCompat.setCompoundDrawableTintList(logo, ColorStateList.valueOf(ACCENT));
            logo.setCompoundDrawablePadding(dp(9));
            navigation.addView(logo);
            navigation.addView(label(monitoring ? "Minecraft Java" : api == null ? "Altare" : api.team, 13, SUB));
        } else tabs.addView(navigation, -2, -2);
        if (monitoring) {
            nav(0, "Monitor", R.drawable.ic_server_stack, this::monitorList, true);
            if (server) {
                nav(1, host.getString(R.string.srv_overview), R.drawable.ic_m3_home, this::monitorDetails, true);
                nav(7, "Overlay", R.drawable.ic_m3_paint, this::overlay, true);
            }
            nav(9, "Altare", R.drawable.ic_m3_link, this::returnToAltare, true);
            return;
        }
        if (api == null) {
            nav(0, "Altare API", R.drawable.ic_m3_link, () -> { if (back != null) login(); else scroll.smoothScrollTo(0, 0); }, true);
            nav(1, "Minecraft Java", R.drawable.ic_m3_globe, () -> scroll.fullScroll(View.FOCUS_DOWN), true);
            return;
        }
        nav(0, "Server", R.drawable.ic_server_stack, this::list, true);
        if (!server) return;
        nav(1, host.getString(R.string.srv_overview), R.drawable.ic_m3_home, this::details, true);
        nav(8, "Console", R.drawable.ic_px_console, this::console, true);
        nav(7, "Overlay", R.drawable.ic_m3_paint, this::overlay, true);
        nav(2, host.getString(R.string.altare_files), R.drawable.ic_px_folder, () -> files("/"), api.can("files"));
        nav(3, host.getString(R.string.srv_plugin), R.drawable.ic_m3_mod, this::plugins, api.can("files"));
        nav(4, "Log", R.drawable.ic_px_sharelog, this::logs, api.can("files"));
        nav(5, host.getString(R.string.srv_backup), R.drawable.ic_m3_download, () -> records(true), api.can("backups"));
        nav(6, host.getString(R.string.srv_activity), R.drawable.ic_m3_bulb, () -> records(false), api.can("activity"));
    }

    private void nav(int index, String title, int icon, Runnable click, boolean enabled) {
        boolean current = index == active;
        if (!wide && !current) {
            ImageButton shortcut = new ImageButton(host);
            // Pixel icons have different intrinsic sizes, up to 120dp. Fit them inside the tap target.
            shortcut.setScaleType(ImageView.ScaleType.FIT_CENTER);
            shortcut.setPadding(dp(12), dp(12), dp(12), dp(12));
            shortcut.setImageResource(icon);
            shortcut.setImageTintList(ColorStateList.valueOf(enabled ? TEXT : 0xff937d99));
            shortcut.setContentDescription(title);
            shortcut.setBackground(new RippleDrawable(ColorStateList.valueOf(0x33ffffff), surface(0x00000000, 24), null));
            shortcut.setEnabled(enabled);
            shortcut.setOnClickListener(v -> { if (!busy) click.run(); });
            if (Build.VERSION.SDK_INT >= 26) shortcut.setTooltipText(title);
            navigation.addView(shortcut, dp(48), dp(48));
            return;
        }
        int color = current ? CARD : TEXT;
        Button item = tone(button(title, click), current ? ACCENT : 0x00000000, color);
        item.setContentDescription(title);
        if (Build.VERSION.SDK_INT >= 26) item.setTooltipText(title);
        item.setGravity(Gravity.CENTER_VERTICAL | Gravity.START);
        item.setTextSize(14);
        item.setEnabled(enabled);
        item.setSelected(current);
        Drawable glyph = androidx.core.content.ContextCompat.getDrawable(host, icon).mutate();
        glyph.setBounds(0, 0, dp(18), dp(18));
        glyph.setTint(enabled ? color : SUB);
        item.setCompoundDrawablesRelative(glyph, null, null, null);
        item.setCompoundDrawablePadding(dp(8));
        navigation.addView(item, wide ? -1 : -2, -2);
        if (current) item.post(() -> {
            if (item.getParent() != navigation) return;
            if (wide) sidebar.scrollTo(0, Math.max(0, item.getBottom() - sidebar.getHeight()));
            else tabs.scrollTo(Math.max(0, item.getLeft() - dp(45)), 0);
        });
    }

    private void page(String title, Runnable parent) {
        cancelRefresh();
        if (overlayPreview != null) {
            workspace.removeView(overlayPreview);
            overlayPreview = null;
        }
        int current = ++generation;
        body.clearFocus();
        body.removeAllViews();
        scroll.scrollTo(0, 0);
        heading.setText(title);
        status.setVisibility(View.GONE);
        back = parent;
        previous.setVisibility(parent == null ? View.GONE : View.VISIBLE);
        rebuildNavigation();
        layoutWorkspace(workspace.getWidth(), workspace.getHeight());
        body.post(() -> {
            if (generation != current || !motion()) return;
            for (int i = 0; i < Math.min(9, body.getChildCount()); i++) {
                View child = body.getChildAt(i);
                child.setAlpha(0f);
                child.setTranslationY(dp(14));
                child.setScaleX(.97f);
                child.setScaleY(.97f);
                child.animate().alpha(1f).translationY(0).scaleX(1f).scaleY(1f).setDuration(520)
                        .setStartDelay(i * 30L)
                        .setInterpolator(Fluid.expressive()).start();
            }
        });
    }

    private void cancelRefresh() {
        checkPage++;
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
        TextView view = label(title, 16, BLUE);
        view.setTypeface(Typeface.DEFAULT_BOLD);
        view.setLetterSpacing(.01f);
        view.setPadding(dp(6), dp(16), dp(6), dp(6));
        body.addView(view);
    }

    private EditText field(String hint) {
        EditText input = new EditText(host);
        input.setSingleLine();
        input.setHint(hint);
        input.setTextColor(TEXT);
        input.setHintTextColor(SUB);
        input.setTextSize(15);
        input.setMinHeight(dp(50));
        GradientDrawable background = surface(CARD, 20);
        background.setStroke(dp(1), 0xff724c80);
        input.setBackground(background);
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
        button.setPadding(dp(10), dp(8), dp(10), dp(8));
        button.setTextSize(14);
        tone(button, CARD, TEXT);
        button.setSingleLine(false);
        button.setAllCaps(false);
        button.setText(label);
        Fluid.pressButtons(button);
        button.setOnClickListener(v -> { if (!busy) click.run(); });
        return button;
    }

    private Button tone(Button button, int color, int foreground) {
        button.setBackground(new RippleDrawable(ColorStateList.valueOf(0x30edbfff), surface(color, 26), null));
        button.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        button.setTextColor(new ColorStateList(new int[][]{{-android.R.attr.state_enabled}, {}}, new int[]{0xffa28aa9, foreground}));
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

    // Measure the available content area after system bars and the navigation rail.
    private void pair(View left, View right) {
        int position = body.indexOfChild(left);
        body.removeView(left);
        body.removeView(right);
        LinearLayout group = new LinearLayout(host) {
            @Override protected void onMeasure(int width, int height) {
                boolean inline = MeasureSpec.getSize(width) >= dp(460);
                setOrientation(inline ? HORIZONTAL : VERTICAL);
                for (int i = 0; i < getChildCount(); i++) {
                    LayoutParams params = (LayoutParams) getChildAt(i).getLayoutParams();
                    params.width = inline ? 0 : -1;
                    params.weight = inline ? 1 : 0;
                }
                super.onMeasure(width, height);
            }
        };
        group.addView(left);
        group.addView(right);
        body.addView(group, position, new LinearLayout.LayoutParams(-1, -2));
    }

    private void message(int label) {
        status.setText(label);
        status.setVisibility(View.VISIBLE);
    }

    private void confirm(String question, Runnable yes) {
        new AlertDialog.Builder(host).setMessage(question).setNegativeButton(android.R.string.cancel, null)
                .setPositiveButton(android.R.string.ok, (d, which) -> yes.run()).show();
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
        selected = null;
        active = 0;
        page(host.getString(R.string.altare_menu), null);
        action(body, "Server Monitor  •  Aternos  ›", this::monitorList);
        section("Altare API");
        text(host.getString(R.string.altare_help));
        text(host.getString(R.string.srv_console_access));
        EditText token = field("alt_…");
        token.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_PASSWORD);
        token.setSaveEnabled(false);
        if (Build.VERSION.SDK_INT >= 26) token.setImportantForAutofill(View.IMPORTANT_FOR_AUTOFILL_NO);
        CheckBox remember = new CheckBox(host);
        remember.setTextColor(TEXT);
        remember.setButtonTintList(ColorStateList.valueOf(ACCENT));
        remember.setText(R.string.altare_remember);
        body.addView(remember);
        text(host.getString(R.string.altare_warning));
        LinearLayout controls = row();
        tone(action(controls, host.getString(R.string.altare_connect), () -> {
            String value = token.getText().toString().trim();
            if (!value.matches("alt_[!-~]+")) { message(R.string.altare_token); return; }
            connect(value, remember.isChecked());
        }), ACCENT, CARD);
        forgetButton(controls);
        section("Minecraft Java");
        EditText address = field("play.example.com:25565");
        action(body, host.getString(R.string.srv_quick), () -> {
            String raw = address.getText().toString().trim();
            String ip = raw.contains(":") ? raw : raw + ":25565";
            if (!validAddress(ip)) { message(R.string.srv_invalid); return; }
            active = 1;
            page("Minecraft Java", this::login);
            network(ip);
        });
    }

    private void forgetButton(LinearLayout controls) {
        action(controls, host.getString(R.string.altare_disconnect), () -> {
            store.forget();
            new ServerOverlay.Settings().save(host);
            if (host instanceof git.artdeell.mojo.game.GameActivity game) game.reloadServerOverlay();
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
        active = 0;
        selected = null;
        page("Altare • " + api.team, null);
        action(body, "Server Monitor  •  Aternos  ›", this::monitorList);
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
                serverAddress = "";
                pluginQuery = pluginVersion = "";
                name = label;
                details();
            });
            card.setGravity(Gravity.START | Gravity.CENTER_VERTICAL);
            card.setPadding(dp(18), dp(14), dp(12), dp(14));
            card.setCompoundDrawablesRelativeWithIntrinsicBounds(R.drawable.ic_server_stack, 0, 0, 0);
            androidx.core.widget.TextViewCompat.setCompoundDrawableTintList(card, ColorStateList.valueOf(ACCENT));
            card.setCompoundDrawablePadding(dp(14));
            Button star = button(pinned ? "★" : "☆", () -> {
                favorites.edit().putBoolean(key, !pinned).apply();
                list();
            });
            line.addView(tone(star, BACKGROUND, pinned ? 0xffffdb86 : SUB), dp(48), dp(52));
        }
        filter(query, value -> {
            for (int i = 0; i < cards.getChildCount(); i++) {
                View child = cards.getChildAt(i);
                child.setVisibility(child.getTag() != null && child.getTag().toString().contains(value) ? View.VISIBLE : View.GONE);
            }
        });
    }

    private void returnToAltare() {
        monitoring = false;
        if (api == null) login(); else list();
    }

    private void monitorList() {
        monitoring = true;
        active = 0;
        page("Server Monitor", this::returnToAltare);
        android.content.SharedPreferences saved = host.getSharedPreferences("aternos_servers", 0);
        section("Minecraft Java");
        EditText input = field("play.example.com:25565");
        input.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_URI);
        text(host.getString(R.string.monitor_address));
        tone(action(body, host.getString(R.string.aternos_monitor), () -> {
            String address = input.getText().toString().trim().toLowerCase(Locale.ROOT);
            if (!address.contains(":") || address.endsWith("]")) address += ":25565";
            if (!validAddress(address)) {
                message(R.string.srv_invalid);
                return;
            }
            saved.edit().putBoolean(address, true).apply();
            openMonitor(address);
        }), ACCENT, CARD);
        action(body, host.getString(R.string.aternos_servers), () -> openPanel("servers"));
        Set<String> addresses = new TreeSet<>(saved.getAll().keySet());
        section("Server   /   " + addresses.size());
        Map<String, Button> cards = new LinkedHashMap<>();
        for (String address : addresses) {
            LinearLayout line = row();
            Button card = action(line, address + "\n…", () -> openMonitor(address));
            card.setGravity(Gravity.START | Gravity.CENTER_VERTICAL);
            cards.put(address, card);
            Button remove = button("×", () -> confirm(host.getString(R.string.aternos_remove, address), () -> {
                saved.edit().remove(address).apply();
                history.remove(address);
                monitorList();
            }));
            remove.setContentDescription(host.getString(R.string.aternos_remove, address));
            line.addView(tone(remove, RED, CORAL), dp(48), dp(48));
        }
        if (cards.isEmpty()) return;
        int page = checkPage;
        repeat = new Runnable() {
            int pending;
            @Override public void run() {
                if (page != checkPage || !dialog.isShowing()) return;
                if (pending == 0 && body.hasWindowFocus()) {
                    pending = cards.size();
                    for (String address : cards.keySet()) checks.execute(() -> {
                        if (page != checkPage) return;
                        MinecraftStatus sample;
                        try { sample = MinecraftStatus.fetch(address); } catch (Exception failure) { sample = null; }
                        MinecraftStatus result = sample;
                        host.runOnUiThread(() -> {
                            if (page != checkPage || !dialog.isShowing()) return;
                            pending--;
                            String summary = host.getString(R.string.altare_unknown);
                            if (result != null) {
                                summary = result.offline ? "Offline" : "● Online   ·   " + result.response + " ms";
                                if (!result.offline && result.online >= 0) summary += "   ·   " + host.getString(R.string.srv_players)
                                        + " " + result.online + (result.max >= 0 ? "/" + result.max : "");
                            }
                            cards.get(address).setText(address + "\n" + summary);
                        });
                    });
                }
                body.postDelayed(this, body.hasWindowFocus() ? 15000 : 1000);
            }
        };
        body.post(repeat);
    }

    private void openMonitor(String address) {
        serverAddress = address;
        name = address.substring(0, address.lastIndexOf(':'));
        monitorDetails();
    }

    private void monitorDetails() {
        active = 1;
        page(name, this::monitorList);
        network(serverAddress);
        LinearLayout controls = row();
        action(controls, host.getString(R.string.altare_refresh), this::monitorDetails);
        action(controls, "Overlay", this::overlay);
        if (!MinecraftStatus.isAternos(name)) return;
        section("Aternos.org");
        text(host.getString(R.string.aternos_panel));
        tone(action(body, "Start / Stop / Restart", () -> openPanel("server")), ACCENT, CARD);
        LinearLayout links = row();
        action(links, "Console", () -> openPanel("console"));
        action(links, "Log", () -> openPanel("log"));
        action(links, host.getString(R.string.altare_files), () -> openPanel("files"));
        action(body, host.getString(R.string.srv_backup), () -> openPanel("backups"));
    }

    private void openPanel(String path) {
        host.startActivity(new android.content.Intent(host, AternosActivity.class).putExtra("page", path));
    }

    private void details() {
        task(() -> api.get(id, "/details"), info -> {
            active = 1;
            page(name, this::list);
            JSONObject location = info.optJSONObject("location");
            String ip = info.isNull("ip") ? "" : info.optString("ip");
            serverAddress = validAddress(ip) ? ip : "";
            String region = location == null ? "" : location.optString("name");
            if (validAddress(ip)) network(ip);
            LinearLayout controls = row();
            for (String signal : new String[]{"start", "restart", "stop"}) {
                String label = Character.toUpperCase(signal.charAt(0)) + signal.substring(1);
                Button control = action(controls, label, () -> confirm(host.getString(R.string.altare_confirm, label, name), () ->
                        task(() -> api.post(id, "/power", new JSONObject().put("signal", signal)), result ->
                                message(result.optBoolean("queued") ? R.string.altare_queued : R.string.altare_sent))));
                if (signal.equals("start")) tone(control, ACCENT, CARD);
                if (signal.equals("stop")) tone(control, CORAL, RED);
                control.setEnabled(api.can("power"));
            }
            action(body, "Console", this::console);
            section(host.getString(R.string.altare_limits) + (region.isEmpty() ? "" : "  ·  " + region));
            LinearLayout resources = row();
            metric(resources, "RAM", selected.optString("memoryMb", "–") + " MB");
            metric(resources, "CPU", selected.optString("cpuPercent", "–") + "%");
            metric(resources, "Disk", selected.optString("diskMb", "–") + " MB");
            if (!api.can("backups") || !api.can("activity")) text(host.getString(R.string.srv_scopes));
            if (!api.can("files") || !api.can("power")) text(host.getString(R.string.altare_access));
            action(body, host.getString(R.string.altare_refresh), this::details);
        });
    }

    private void overlay() {
        active = 7;
        page("Overlay  /  " + name, monitoring ? this::monitorDetails : this::details);
        ServerOverlay.Settings s = ServerOverlay.Settings.read(host);
        s.address = serverAddress;
        s.server = monitoring ? "" : id;
        if (monitoring) s.memory = s.tps = false;
        FrameLayout preview = new FrameLayout(host);
        overlayPreview = preview;
        GradientDrawable scene = new GradientDrawable(GradientDrawable.Orientation.TL_BR,
                new int[]{0xff763694, 0xffad67db, 0xff88416e});
        scene.setCornerRadius(dp(26));
        preview.setBackground(scene);
        preview.setClipToOutline(true);
        workspace.addView(preview, 0, new LinearLayout.LayoutParams(-1, dp(160)));
        layoutWorkspace(workspace.getWidth(), workspace.getHeight());
        ImageView bloom = new ImageView(host);
        bloom.setImageResource(R.drawable.ic_altare_bloom);
        bloom.setImageTintList(ColorStateList.valueOf(0x77ffe1ff));
        preview.addView(bloom, new FrameLayout.LayoutParams(dp(64), dp(64), Gravity.CENTER));
        section(host.getString(R.string.hud_preview));
        TextView sample = new TextView(host);
        preview.addView(sample);
        Runnable refresh = () -> {
            s.style(sample, true);
            if (preview.getHeight() > 0 && s.vertical) {
                int lines = (s.state ? 1 : 0) + (s.memory ? 1 : 0) + (s.ping ? 1 : 0) + (s.tps ? 1 : 0);
                float available = Math.max(dp(6), preview.getHeight() - dp(24));
                sample.setTextSize(android.util.TypedValue.COMPLEX_UNIT_PX,
                        Math.min(sample.getTextSize(), available / (1.4f * Math.max(1, lines))));
            }
            sample.setText(s.format(host, 1, 1536, 42, 19.9));
            sample.setVisibility(sample.length() == 0 ? View.GONE : View.VISIBLE);
        };
        preview.addOnLayoutChangeListener((v, l, t, r, b, ol, ot, or, ob) -> {
            if (b - t != ob - ot || r - l != or - ol) refresh.run();
        });
        refresh.run();
        LinearLayout master = row();
        overlaySwitch(master, "Overlay", s.enabled, value -> s.enabled = value);
        overlaySwitch(master, host.getString(R.string.hud_background), s.background, value -> {
            s.background = value; refresh.run();
        });
        LinearLayout local = row();
        overlaySwitch(local, host.getString(R.string.hud_state), s.state, value -> { s.state = value; refresh.run(); });
        if (!monitoring) overlaySwitch(local, host.getString(R.string.hud_memory), s.memory, value -> { s.memory = value; refresh.run(); });
        LinearLayout remote = monitoring ? local : row();
        if (!monitoring) overlaySwitch(remote, "TPS", s.tps, value -> { s.tps = value; refresh.run(); });
        overlaySwitch(remote, "Ping", s.ping, value -> { s.ping = value; refresh.run(); });
        section(host.getString(R.string.hud_position));
        String[] arrows = {"↖", "↑", "↗", "←", "●", "→", "↙", "↓", "↘"};
        String[] positions = host.getResources().getStringArray(R.array.hud_positions);
        Button[] grid = new Button[9];
        Runnable select = () -> {
            for (int i = 0; i < grid.length; i++) {
                boolean chosen = i == s.position;
                tone(grid[i], chosen ? ACCENT : CARD, chosen ? CARD : BLUE).setSelected(chosen);
            }
            refresh.run();
        };
        for (int r = 0; r < 3; r++) {
            LinearLayout line = row();
            for (int c = 0; c < 3; c++) {
                int index = r * 3 + c;
                grid[index] = action(line, arrows[index] + "  " + positions[index], () -> {
                    s.position = index; select.run();
                });
            }
        }
        select.run();
        section(host.getString(R.string.hud_direction));
        LinearLayout direction = row();
        Button right = action(direction, host.getString(R.string.hud_right), () -> {});
        Button down = action(direction, host.getString(R.string.hud_down), () -> {});
        Runnable orient = () -> {
            tone(right, s.vertical ? CARD : ACCENT, s.vertical ? BLUE : CARD).setSelected(!s.vertical);
            tone(down, s.vertical ? ACCENT : CARD, s.vertical ? CARD : BLUE).setSelected(s.vertical);
            refresh.run();
        };
        right.setOnClickListener(v -> { s.vertical = false; orient.run(); });
        down.setOnClickListener(v -> { s.vertical = true; orient.run(); });
        orient.run();
        overlaySlider(R.string.hud_size, 9, 28, 1, s.size, "sp", value -> { s.size = value; refresh.run(); });
        overlaySlider(R.string.hud_opacity, 0, 100, 5, s.opacity, "%", value -> { s.opacity = value; refresh.run(); });
        overlaySlider(R.string.hud_interval, 3000, 30000, 1000, s.interval, "ms", value -> s.interval = value);
        if (!monitoring) {
            TextView diagnostics = text("");
            action(body, "Cek MojoMonitor", () -> task(() -> new ServerOverlay.Monitor(host).diagnose(id), diagnostics::setText));
            text(host.getString(R.string.hud_info));
        }
        tone(action(body, host.getString(R.string.global_save), () -> {
            if (s.enabled && !(s.state || s.memory || s.tps || s.ping)) { message(R.string.hud_choose); return; }
            if (!s.save(host)) { message(R.string.hud_error); return; }
            if (host instanceof git.artdeell.mojo.game.GameActivity game) game.reloadServerOverlay();
            message(R.string.hud_saved);
            scroll.smoothScrollTo(0, 0);
        }), ACCENT, CARD);
    }

    private void overlaySwitch(LinearLayout line, String title, boolean checked, Consumer<Boolean> change) {
        androidx.appcompat.widget.SwitchCompat toggle = new androidx.appcompat.widget.SwitchCompat(host);
        toggle.setShowText(false);
        toggle.setText(title);
        toggle.setTextColor(TEXT);
        toggle.setTextSize(14);
        int[][] states = {{android.R.attr.state_checked}, {}};
        toggle.setTrackTintList(new ColorStateList(states, new int[]{ACCENT, 0xff806288}));
        toggle.setThumbTintList(new ColorStateList(states, new int[]{CARD, TEXT}));
        toggle.setSwitchPadding(dp(6));
        toggle.setBackground(surface(checked ? SELECTED : CARD, 22));
        toggle.setPadding(dp(10), dp(6), dp(10), dp(6));
        toggle.setMinHeight(dp(48));
        toggle.setChecked(checked);
        toggle.setOnCheckedChangeListener((view, value) -> {
            view.setBackground(surface(value ? SELECTED : CARD, 22));
            view.animate().cancel();
            view.animate().scaleX(.95f).scaleY(.95f).setDuration(150)
                    .setInterpolator(Fluid.pressIn())
                    .withEndAction(() -> view.animate().scaleX(1f).scaleY(1f).setDuration(520)
                            .setInterpolator(Fluid.pressOut()).start()).start();
            change.accept(value);
        });
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(0, -2, 1);
        params.setMargins(dp(3), dp(3), dp(3), dp(3));
        line.addView(toggle, params);
    }

    private void overlaySlider(int title, int min, int max, int step, int initial, String unit, Consumer<Integer> change) {
        TextView caption = text("");
        SeekBar slider = new SeekBar(host) {
            final android.graphics.Paint pen = new android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG);
            final android.graphics.Path track = new android.graphics.Path();

            @Override protected synchronized void onDraw(android.graphics.Canvas canvas) {
                float start = getPaddingLeft(), end = getWidth() - getPaddingRight();
                float middle = getHeight() / 2f;
                float x = start + (end - start) * getProgress() / Math.max(1f, getMax());
                canvas.save();
                if (getLayoutDirection() == View.LAYOUT_DIRECTION_RTL) canvas.scale(-1, 1, getWidth() / 2f, middle);
                pen.setStyle(android.graphics.Paint.Style.STROKE);
                pen.setStrokeCap(android.graphics.Paint.Cap.ROUND);
                pen.setStrokeWidth(dp(5));
                pen.setColor(SELECTED);
                if (x + dp(8) < end) canvas.drawLine(x + dp(8), middle, end, middle, pen);
                pen.setColor(ACCENT);
                track.rewind();
                track.moveTo(start, middle);
                for (float i = start; i < x - dp(8); i += Math.max(1, dp(1))) {
                    float wave = title == R.string.hud_interval ? (float) Math.sin((i - start) * Math.PI / dp(11)) * dp(3) : 0;
                    track.lineTo(i, middle + wave);
                }
                canvas.drawPath(track, pen);
                canvas.restore();
                super.onDraw(canvas);
            }
        };
        slider.setMax((max - min) / step);
        slider.setProgress((initial - min) / step);
        slider.setProgressDrawable(new ColorDrawable(android.graphics.Color.TRANSPARENT));
        slider.setPadding(dp(16), 0, dp(16), 0);
        GradientDrawable handle = surface(BLUE, 3);
        handle.setSize(dp(5), dp(30));
        slider.setThumb(handle);
        slider.setThumbTintList(ColorStateList.valueOf(BLUE));
        Consumer<Integer> display = value -> {
            caption.setText(host.getString(title) + "  ·  " + value + " " + unit);
            slider.setContentDescription(caption.getText());
        };
        display.accept(initial);
        slider.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            public void onProgressChanged(SeekBar bar, int progress, boolean user) {
                int value = min + progress * step;
                display.accept(value);
                change.accept(value);
            }
            public void onStartTrackingTouch(SeekBar bar) {}
            public void onStopTrackingTouch(SeekBar bar) {}
        });
        body.addView(slider, -1, dp(48));
    }

    private boolean validAddress(String address) {
        if (!address.matches("(?:[a-zA-Z0-9][a-zA-Z0-9.-]{0,252}|\\[[a-fA-F0-9:]+\\]):[0-9]{1,5}")) return false;
        int port = Integer.parseInt(address.substring(address.lastIndexOf(':') + 1));
        return port > 0 && port <= 65535;
    }

    private void metric(LinearLayout row, String key, String value) {
        TextView card = label(key + "\n" + value, 14, TEXT);
        card.setGravity(Gravity.CENTER);
        card.setBackground(surface(CARD, 16));
        card.setPadding(dp(3), dp(13), dp(3), dp(13));
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(0, -2, 1);
        params.setMargins(dp(3), dp(3), dp(3), dp(3));
        row.addView(card, params);
    }

    private void network(String ip) {
        LinearLayout actions = row();
        Button address = action(actions, ip + "  ⧉", () -> {
            ((ClipboardManager) host.getSystemService(android.content.Context.CLIPBOARD_SERVICE)).setPrimaryClip(ClipData.newPlainText("Minecraft", ip));
            message(R.string.altare_copied);
        });
        address.setContentDescription(host.getString(R.string.altare_copy) + " " + ip);
        address.setSingleLine(true);
        address.setEllipsize(TextUtils.TruncateAt.MIDDLE);
        if (host instanceof LauncherActivity launcher) {
            tone(action(actions, host.getString(R.string.altare_join), () -> confirm(host.getString(R.string.altare_join_confirm, ip), () -> {
                dialog.dismiss();
                launcher.launchSelected(ip);
            })), ACCENT, CARD);
        }
        if (!history.containsKey(ip)) history.put(ip, new ArrayList<>());
        ArrayList<MinecraftStatus> samples = history.get(ip);
        LinearLayout graphs = row();
        TextView state = label("Minecraft Java", 15, 0xff452a01);
        state.setTypeface(Typeface.DEFAULT_BOLD);
        state.setGravity(Gravity.CENTER_VERTICAL);
        state.setPadding(dp(12), dp(6), dp(12), dp(6));
        state.setMaxLines(4);
        state.setEllipsize(TextUtils.TruncateAt.END);
        state.setBackground(surface(0xffe4fba4, 24));
        StatusChart online = new StatusChart(host, samples, true, CARD);
        StatusChart latency = new StatusChart(host, samples, false, CARD);
        int chartHeight = dp(Math.round(98 * Math.min(1.45f, Math.max(1f, host.getResources().getConfiguration().fontScale))));
        for (StatusChart chart : new StatusChart[]{online, latency}) {
            LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(0, chartHeight, 1);
            params.setMargins(dp(3), dp(3), dp(3), dp(3));
            chart.setBackground(surface(chart == online ? ACCENT : CORAL, 24));
            graphs.addView(chart, params);
        }
        LinearLayout stateRow = row();
        graphs.addOnLayoutChangeListener((v, l, t, r, b, ol, ot, or, ob) -> v.post(() -> {
            if (!graphs.isAttachedToWindow()) return;
            boolean inline = graphs.getWidth() >= dp(435);
            LinearLayout target = inline ? graphs : stateRow;
            if (state.getParent() == target) return;
            if (state.getParent() != null) ((LinearLayout) state.getParent()).removeView(state);
            LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(inline ? 0 : -1, inline ? chartHeight : -2, inline ? 1 : 0);
            params.setMargins(dp(3), dp(3), dp(3), dp(3));
            target.addView(state, params);
        }));
        TextView description = monitoring ? text("") : null;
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
                    state.setText(value == null ? host.getString(R.string.altare_unknown) : value.offline ? "Offline" : "●  Online\n" + value.version);
                    if (description != null) description.setText(value == null ? host.getString(MinecraftStatus.isAternos(name)
                            ? R.string.aternos_address : R.string.monitor_address) : value.motd);
                    online.refresh(motion());
                    latency.refresh(motion());
                });
            });
        };
        Runnable repeatSample = new Runnable() {
            public void run() {
                if (body.hasWindowFocus()) sample.run();
                if (dialog.isShowing() && page == generation) body.postDelayed(this, body.hasWindowFocus() ? 15000 : 1000);
            }
        };
        repeat = repeatSample;
        body.post(repeatSample);
    }

    private String read(String path) throws Exception {
        return api.get(id, "/files/contents?path=" + Uri.encode(path)).getString("content");
    }

    private void console() {
        active = 8;
        page("Console  /  " + name, this::details);
        AltareApi client = api;
        String server = id;
        boolean send = client.can("schedules"), logs = client.can("files");
        if (!send || !logs) text(host.getString(R.string.srv_console_access));
        TextView state = text(host.getString(R.string.srv_console_help));
        EditText input = field(host.getString(R.string.srv_console_hint));
        input.setTypeface(Typeface.MONOSPACE);
        input.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS);
        input.setImeOptions(android.view.inputmethod.EditorInfo.IME_ACTION_SEND);
        input.setEnabled(send);
        LinearLayout controls = row();
        TextView output = text("");
        output.setTypeface(Typeface.MONOSPACE);
        output.setTextSize(12);
        output.setTextIsSelectable(true);
        output.setBackground(surface(0xff090e16, 14));
        output.setVisibility(logs ? View.VISIBLE : View.GONE);
        boolean[] refreshing = {false};
        Runnable refresh = () -> {
            if (!logs || refreshing[0] || output.getParent() != body || busy || !dialog.isShowing()) return;
            refreshing[0] = true;
            worker.execute(() -> {
                String result;
                try {
                    String raw = client.get(server, "/files/contents?path=" + Uri.encode("/logs/latest.log")).getString("content").trim();
                    String tail = raw.substring(Math.max(0, raw.length() - 6000));
                    String[] lines = tail.split("\n");
                    StringBuilder recent = new StringBuilder();
                    for (int i = Math.max(0, lines.length - 16); i < lines.length; i++) recent.append(lines[i]).append('\n');
                    result = recent.toString().trim();
                } catch (Exception e) { result = host.getString(R.string.srv_console_log_error); }
                String value = result;
                host.runOnUiThread(() -> {
                    refreshing[0] = false;
                    if (output.getParent() == body && dialog.isShowing()) output.setText(value);
                });
            });
        };
        Runnable submit = () -> {
            if (busy || !send || input.getParent() != body) return;
            String original = input.getText().toString();
            String command = original.trim().replaceFirst("^/", "").trim();
            if (command.isEmpty() || command.matches("(?s).*\\p{Cntrl}.*")) {
                input.setError(host.getString(R.string.srv_console_hint));
                return;
            }
            state.setText(R.string.srv_console_wait);
            task(() -> {
                try { return client.sendCommand(server, command) ? R.string.altare_sent : R.string.srv_console_cleanup; }
                catch (AltareApi.Failure e) {
                    if (e.code == 403) return R.string.altare_denied;
                    return R.string.srv_console_failed;
                } catch (Exception e) { return R.string.srv_console_failed; }
            }, message -> {
                state.setText(message);
                if (message == R.string.altare_sent || message == R.string.srv_console_cleanup) {
                    if (original.contentEquals(input.getText())) input.setText("");
                    refresh.run();
                }
            });
        };
        tone(action(controls, host.getString(R.string.srv_console_send), submit), ACCENT, CARD).setEnabled(send);
        input.setOnEditorActionListener((v, action, event) -> {
            if (action == android.view.inputmethod.EditorInfo.IME_ACTION_SEND ||
                    (event != null && event.getKeyCode() == android.view.KeyEvent.KEYCODE_ENTER)) {
                if (event == null || (event.getAction() == android.view.KeyEvent.ACTION_DOWN && event.getRepeatCount() == 0)) submit.run();
                return true;
            }
            return false;
        });
        if (logs) {
            action(controls, host.getString(R.string.altare_refresh), refresh);
            refresh.run();
        }
    }

    private void logs() {
        task(() -> read("/logs/latest.log"), log -> {
            active = 4;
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
            output.setBackground(surface(0xff090e16, 14));
            output.setTextColor(0xffd6e4fa);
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
            active = 2;
            page(name + " • " + path, path.equals("/") ? this::details : () -> files(parent));
            LinearLayout controls = row();
            action(controls, host.getString(R.string.srv_new_file), () -> change(path, null, false));
            action(controls, host.getString(R.string.srv_new_folder), () -> change(path, null, true));
            if (api.can("files")) {
                tone(action(controls, host.getString(R.string.srv_upload), () -> {
                    uploadFolder = path;
                    uploadPicker.launch("*/*");
                }), ACCENT, CARD);
            }
            action(controls, host.getString(R.string.altare_refresh), () -> files(path));
            browser(path, items, false);
        });
    }

    private void upload(String folder, android.net.Uri uri) {
        task(() -> {
            android.database.Cursor cursor = host.getContentResolver().query(uri, null, null, null, null);
            String name = null;
            if (cursor != null) {
                try {
                    if (cursor.moveToFirst()) {
                        int index = cursor.getColumnIndex(android.provider.OpenableColumns.DISPLAY_NAME);
                        if (index >= 0) name = cursor.getString(index);
                    }
                } finally { cursor.close(); }
            }
            if (name == null || !validLeaf(name)) throw new IOException(host.getString(R.string.srv_invalid));
            String link = api.post(id, "/files/uploads/url", new JSONObject().put("directory", folder))
                    .getString("url");
            api.upload(link, name, uri, host.getContentResolver());
            return name;
        }, name -> {
            Toast.makeText(host, host.getString(R.string.srv_uploaded, name), Toast.LENGTH_LONG).show();
            files(folder);
        });
    }

    private void records(boolean backups) {
        task(() -> api.get(id, backups ? "/backups" : "/activity").getJSONArray("items"), items -> {
            active = backups ? 5 : 6;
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

    private void browser(String path, JSONArray items, boolean plugins) {
        ArrayList<JSONObject> entries = new ArrayList<>();
        for (int i = 0; i < items.length(); i++) {
            JSONObject entry = items.optJSONObject(i);
            if (entry == null || entry.optBoolean("isSymlink") || !validLeaf(entry.optString("name"))) continue;
            if (plugins && !entry.optBoolean("isFile")) continue;
            if (plugins && !entry.optString("name").matches("(?i).+\\.jar(\\.disabled)?")) continue;
            entries.add(entry);
        }
        EditText query = field(plugins ? host.getString(R.string.srv_local_search)
                : host.getString(R.string.srv_search) + "  •  " + entries.size());
        LinearLayout filters = plugins ? row() : null;
        CheckBox size = new CheckBox(host);
        size.setText(R.string.srv_sort);
        size.setTextColor(SUB);
        size.setButtonTintList(ColorStateList.valueOf(ACCENT));
        body.addView(size);
        LinearLayout rows = column();
        body.addView(rows, -1, -2);
        class Listing {
            int limit = 40;
            int state;
            void select(int index) {
                state = index;
                limit = 40;
                for (int i = 0; i < filters.getChildCount(); i++) {
                    Button chip = (Button) filters.getChildAt(i);
                    chip.setSelected(i == state);
                    tone(chip, i == state ? ACCENT : CARD, i == state ? CARD : BLUE);
                }
                render();
            }
            void render() {
                rows.removeAllViews();
                String needle = query.getText().toString().trim().toLowerCase(Locale.ROOT);
                int count = 0;
                for (JSONObject entry : entries) {
                    String leaf = entry.optString("name");
                    if (!leaf.toLowerCase(Locale.ROOT).contains(needle)) continue;
                    boolean disabled = plugins && isDisabled(leaf);
                    if (state == 1 && disabled || state == 2 && !disabled) continue;
                    if (++count > limit) {
                        action(rows, host.getString(R.string.srv_more), () -> { limit += 40; render(); });
                        break;
                    }
                    String full = child(path, leaf);
                    boolean file = entry.optBoolean("isFile");
                    Runnable options = () -> fileOptions(path, full, file, plugins);
                    String info = file ? android.text.format.Formatter.formatFileSize(host, entry.optLong("size")) : "Folder";
                    String modified = entry.optString("modifiedAt", "");
                    if (modified.length() >= 10) info += "   ·   " + modified.substring(0, 10);
                    if (plugins) {
                        String status = host.getString(disabled ? R.string.srv_filter_disabled : R.string.srv_filter_enabled);
                        String icon = pluginIcons().getString(iconKey(leaf), "");
                        pluginCard(rows, icon, leaf, status + "  ·  " + info, "", disabled ? SUB : 0xffa8f4be, options);
                        continue;
                    }
                    LinearLayout line = new LinearLayout(host);
                    line.setGravity(Gravity.CENTER_VERTICAL);
                    rows.addView(line, -1, -2);
                    Button open = action(line, leaf + "\n" + info, () -> {
                        if (!file) files(full);
                        else if (entry.optLong("size") > 131072 || !leaf.matches("(?i).+\\.(txt|properties|json|yml|yaml|toml|cfg|conf|ini|xml|mcmeta|md)"))
                            message(R.string.altare_text);
                        else edit(path, full);
                    });
                    open.setGravity(Gravity.START | Gravity.CENTER_VERTICAL);
                    open.setTextColor(!file ? BLUE : TEXT);
                    if (!file) {
                        open.setCompoundDrawablesRelativeWithIntrinsicBounds(R.drawable.ic_px_folder, 0, 0, 0);
                        androidx.core.widget.TextViewCompat.setCompoundDrawableTintList(open, ColorStateList.valueOf(BLUE));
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
        if (plugins) {
            int disabled = 0;
            for (JSONObject entry : entries) if (isDisabled(entry.optString("name"))) disabled++;
            int[] counts = {entries.size(), entries.size() - disabled, disabled};
            int[] labels = {R.string.srv_filter_all, R.string.srv_filter_enabled, R.string.srv_filter_disabled};
            for (int i = 0; i < labels.length; i++) {
                int index = i;
                Button chip = action(filters, host.getString(labels[i]) + " (" + counts[i] + ")", () -> listing.select(index));
                chip.setTextSize(13);
                if (i == 0) tone(chip, ACCENT, CARD).setSelected(true);
            }
        }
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
            boolean disabled = isDisabled(path);
            String target = disabled ? path.substring(0, path.length() - 9) : path + ".disabled";
            String title = host.getString(disabled ? R.string.srv_enable : R.string.srv_disable);
            text(host.getString(R.string.srv_plugin_tip));
            action(body, title, () -> confirm(title + " " + path + "?", () -> move(path, target, reload)));
        }
        action(body, host.getString(R.string.srv_move), () -> change(folder, path, !file));
        if (file && !plugin) action(body, host.getString(R.string.srv_copy), () ->
                task(() -> api.post(id, "/files/copy", new JSONObject().put("location", path)), ignored -> reload.run()));
        tone(action(body, host.getString(R.string.srv_delete), () -> confirm(host.getString(R.string.srv_delete_confirm, path, name), () ->
                task(() -> api.post(id, "/files/delete", new JSONObject().put("paths", new JSONArray().put(path))), ignored -> {
                    if (folder.equals("/plugins")) pluginIcons().edit().remove(iconKey(path.substring(path.lastIndexOf('/') + 1))).apply();
                    reload.run();
                }))), CORAL, RED);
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
        }), ACCENT, CARD);
    }

    private static boolean isDisabled(String file) {
        return file.toLowerCase(Locale.ROOT).endsWith(".disabled");
    }

    private android.content.SharedPreferences pluginIcons() {
        return host.getSharedPreferences("altare_plugin_icons", Activity.MODE_PRIVATE);
    }

    // The file API provides no project ID. Keep the catalog association across enable/disable.
    private String iconKey(String file) {
        return id + "/" + (isDisabled(file) ? file.substring(0, file.length() - 9) : file);
    }

    private void pluginCard(LinearLayout parent, String url, String title, String meta,
                            String description, int color, Runnable click) {
        LinearLayout card = new LinearLayout(host);
        card.setGravity(Gravity.CENTER_VERTICAL);
        card.setPadding(dp(12), dp(12), dp(12), dp(12));
        card.setBackground(new RippleDrawable(ColorStateList.valueOf(0x30edbfff), surface(CARD, 24), null));
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(-1, -2);
        params.setMargins(dp(3), dp(4), dp(3), dp(4));
        parent.addView(card, params);
        ImageView logo = new ImageView(host);
        logo.setBackground(surface(SELECTED, 16));
        logo.setClipToOutline(true);
        logo.setScaleType(ImageView.ScaleType.FIT_CENTER);
        card.addView(logo, dp(48), dp(48));
        ImageLoader.load(logo, url.startsWith("https://cdn.modrinth.com/data/") ? url : null,
                dp(48), R.drawable.ic_m3_mod);
        LinearLayout content = column();
        card.addView(content, new LinearLayout.LayoutParams(0, -2, 1));
        TextView heading = label(title, 16, TEXT);
        heading.setTypeface(Typeface.DEFAULT_BOLD);
        heading.setMaxLines(2);
        heading.setEllipsize(TextUtils.TruncateAt.END);
        heading.setPadding(dp(10), 0, dp(4), 0);
        content.addView(heading);
        TextView detail = label(meta, 13, color);
        detail.setPadding(dp(10), dp(3), dp(4), 0);
        content.addView(detail);
        if (!description.isEmpty()) {
            TextView summary = label(description, 14, SUB);
            summary.setPadding(dp(10), dp(6), dp(4), 0);
            if (click != null) {
                summary.setMaxLines(2);
                summary.setEllipsize(TextUtils.TruncateAt.END);
            }
            content.addView(summary);
        }
        if (click != null) {
            TextView arrow = label("›", 22, BLUE);
            arrow.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
            card.addView(arrow);
            card.setFocusable(true);
            card.setOnClickListener(v -> { if (!busy) click.run(); });
        }
    }

    private void projectCard(JSONObject hit, Runnable click) {
        String count = java.text.NumberFormat.getIntegerInstance().format(hit.optLong("downloads"));
        String meta = hit.optString("author") + "  ·  " + host.getString(R.string.srv_download_count, count);
        pluginCard(body, hit.optString("icon_url"), hit.optString("title"), meta,
                hit.optString("description"), BLUE, click);
    }

    private void plugins() {
        active = 3;
        page(host.getString(R.string.srv_plugin), this::details);
        section(name + "  /  Modrinth");
        EditText query = field("LuckPerms, WorldEdit…");
        EditText version = field(host.getString(R.string.srv_version));
        query.setText(pluginQuery);
        version.setText(pluginVersion);
        pair(query, version);
        LinearLayout buttons = row();
        tone(action(buttons, host.getString(R.string.srv_search), () -> searchPlugins(query.getText().toString().trim(), version.getText().toString().trim())), ACCENT, CARD);
        action(buttons, "/plugins", () -> files("/plugins"));
        action(buttons, host.getString(R.string.altare_refresh), this::plugins);
        section(host.getString(R.string.srv_collection));
        text(host.getString(R.string.srv_plugin_tip));
        task(() -> directory("/plugins"), items -> browser("/plugins", items, true));
    }

    private void searchPlugins(String query, String version) {
        pluginQuery = query;
        pluginVersion = version;
        JSONArray facets = new JSONArray().put(new JSONArray().put("project_type:plugin"))
                .put(new JSONArray().put("categories:paper").put("categories:spigot").put("categories:bukkit").put("categories:purpur"));
        if (!version.isEmpty()) facets.put(new JSONArray().put("versions:" + version));
        task(() -> new JSONObject(AltareApi.catalog("search?limit=20&query=" + Uri.encode(query) + "&facets=" + Uri.encode(facets.toString()))).getJSONArray("hits"), results -> {
            page(query.isEmpty() ? "Modrinth" : "Modrinth  /  " + query, this::plugins);
            if (!version.isEmpty()) section("Minecraft " + version);
            if (results.length() == 0) text(host.getString(R.string.srv_empty));
            for (int i = 0; i < results.length(); i++) {
                JSONObject hit = results.optJSONObject(i);
                if (hit == null) continue;
                projectCard(hit, () -> versions(hit, query, version));
            }
        });
    }

    private void versions(JSONObject hit, String query, String version) {
        String loaders = Uri.encode("[\"paper\",\"spigot\",\"bukkit\",\"purpur\"]");
        String game = version.isEmpty() ? "" : "&game_versions=" + Uri.encode(new JSONArray().put(version).toString());
        task(() -> new JSONArray(AltareApi.catalog("project/" + Uri.encode(hit.getString("project_id")) + "/version?loaders=" + loaders + game)), releases -> {
            page(hit.optString("title"), () -> searchPlugins(query, version));
            projectCard(hit, null);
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
                        pluginIcons().edit().putString(iconKey(filename), hit.optString("icon_url")).apply();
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
                message(R.string.altare_text); return;
            }
            page(path, () -> files(folder));
            EditText input = field(path);
            input.setSingleLine(false);
            input.setMinLines(8);
            input.setText(original);
            input.setGravity(Gravity.TOP);
            tone(action(body, host.getString(R.string.global_save), () -> {
                String value = input.getText().toString();
                task(() -> api.post(id, "/files/write", new JSONObject().put("path", path).put("content", value)),
                        ignored -> { Toast.makeText(host, R.string.altare_saved, Toast.LENGTH_SHORT).show(); files(folder); });
            }), ACCENT, CARD);
        });
    }
}
