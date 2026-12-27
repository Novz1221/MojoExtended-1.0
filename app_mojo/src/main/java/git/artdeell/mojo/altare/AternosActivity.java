package git.artdeell.mojo.altare;

import android.app.Activity;
import android.content.Intent;
import android.graphics.Color;
import android.net.Uri;
import android.os.Bundle;
import android.view.ViewGroup;
import android.webkit.*;
import android.widget.*;
import git.artdeell.mojo.R;

/** Manual official panel, always in the launcher process. No native JS bridge. */
public final class AternosActivity extends Activity {
    private WebView web;
    private String start;
    private TextView notice;

    private static boolean trusted(Uri uri) {
        return "https".equalsIgnoreCase(uri.getScheme()) && uri.getUserInfo() == null
                && "aternos.org".equalsIgnoreCase(uri.getHost()) && (uri.getPort() == -1 || uri.getPort() == 443);
    }

    @Override protected void onCreate(Bundle state) {
        super.onCreate(state);
        String page = getIntent().getStringExtra("page");
        if (page == null || !page.matches("servers|server|console|log|files|backups")) page = "servers";
        start = "https://aternos.org/" + page + "/";
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackgroundColor(0xff160e19);
        androidx.core.view.WindowCompat.setDecorFitsSystemWindows(getWindow(), false);
        androidx.core.view.ViewCompat.setOnApplyWindowInsetsListener(root, (v, i) -> {
            androidx.core.graphics.Insets b = i.getInsets(androidx.core.view.WindowInsetsCompat.Type.systemBars()
                    | androidx.core.view.WindowInsetsCompat.Type.displayCutout() | androidx.core.view.WindowInsetsCompat.Type.ime());
            v.setPadding(b.left, b.top, b.right, b.bottom);
            return i;
        });
        LinearLayout bar = new LinearLayout(this);
        root.addView(bar, -1, -2);
        control(bar, "×", R.string.srv_close, this::finish);
        control(bar, "Aternos", R.string.aternos_servers, () -> { if (web != null) web.loadUrl("https://aternos.org/servers/"); });
        control(bar, "↻", R.string.altare_refresh, () -> { if (web != null) web.loadUrl(start); });
        control(bar, "Browser ↗", R.string.aternos_browser, this::browser);
        notice = new TextView(this);
        notice.setTextColor(Color.WHITE);
        notice.setPadding(16, 8, 16, 8);
        notice.setText(R.string.aternos_panel);
        root.addView(notice, -1, -2);
        setContentView(root);
        try {
            web = new WebView(this);
            WebSettings settings = web.getSettings();
            settings.setAllowFileAccess(false);
            settings.setAllowContentAccess(false);
            settings.setMixedContentMode(WebSettings.MIXED_CONTENT_NEVER_ALLOW);
            settings.setDomStorageEnabled(true);
            settings.setJavaScriptEnabled(true);
            web.setWebChromeClient(new WebChromeClient());
            web.setWebViewClient(new WebViewClient() {
                @Override public boolean shouldOverrideUrlLoading(WebView view, String url) {
                    if (trusted(Uri.parse(url))) return false;
                    notice.setText(R.string.aternos_browser);
                    return true;
                }
                @Override public boolean shouldOverrideUrlLoading(WebView view, WebResourceRequest request) {
                    return request.isForMainFrame() && shouldOverrideUrlLoading(view, request.getUrl().toString());
                }
                @Override public void onReceivedError(WebView view, int code, String reason, String url) {
                    notice.setText(R.string.aternos_browser);
                }
            });
            root.addView(web, new LinearLayout.LayoutParams(-1, 0, 1));
            web.loadUrl(start);
        } catch (RuntimeException | LinkageError unavailable) {
            notice.setText(R.string.aternos_browser);
        }
    }

    private void control(LinearLayout bar, String title, int description, Runnable click) {
        Button button = new Button(this);
        button.setText(title);
        button.setContentDescription(getString(description));
        button.setAllCaps(false);
        button.setTextColor(0xffedbfff);
        button.setPadding(2, 0, 2, 0);
        button.setOnClickListener(v -> click.run());
        bar.addView(button, new LinearLayout.LayoutParams(0, -2, title.length() > 1 ? 2 : 1));
    }

    private void browser() {
        try {
            startActivity(new Intent(Intent.ACTION_VIEW, Uri.parse(start)));
        } catch (android.content.ActivityNotFoundException missing) {
            notice.setText(start);
            notice.setTextIsSelectable(true);
        }
    }

    @Override public void onBackPressed() {
        if (web != null && web.canGoBack()) web.goBack(); else finish();
    }

    @Override protected void onPause() {
        if (web != null) web.onPause();
        super.onPause();
    }

    @Override protected void onResume() {
        super.onResume();
        if (web != null) web.onResume();
    }

    @Override protected void onDestroy() {
        if (web != null) {
            if (web.getParent() instanceof ViewGroup parent) parent.removeView(web);
            web.destroy();
        }
        super.onDestroy();
    }
}
