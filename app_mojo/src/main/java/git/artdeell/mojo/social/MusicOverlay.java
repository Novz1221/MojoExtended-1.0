package git.artdeell.mojo.social;

import android.app.Activity;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.util.DisplayMetrics;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.FrameLayout;

import androidx.core.content.res.ResourcesCompat;

import git.artdeell.mojo.R;

/**
 * Menu Musik di dalam game: kartu pemutar melayang di kiri atas layar. Dibuka dari menu samping game.
 * Musiknya tetap berjalan walau kartu ditutup (pemutarnya disimpan oleh MusicPlayer).
 */
public final class MusicOverlay {
    private static final int C_PANEL = 0xFF3D3D3D;

    private final Activity act;
    private final ViewGroup host;
    private FrameLayout panel;

    public MusicOverlay(Activity activity, ViewGroup host) {
        this.act = activity;
        this.host = host;
    }

    public boolean isShown() {
        return panel != null;
    }

    public void toggle() {
        if (panel != null) hide(); else show();
    }

    public void show() {
        if (panel != null) return;
        Typeface font = null;
        try {
            font = ResourcesCompat.getFont(act, R.font.minecraft_ten);
        } catch (Throwable ignored) { }

        float d = act.getResources().getDisplayMetrics().density;
        panel = new FrameLayout(act);
        GradientDrawable bg = new GradientDrawable();
        bg.setColor(C_PANEL);
        bg.setCornerRadius(18 * d);
        panel.setBackground(bg);
        panel.setClickable(true); // sentuhan di kartu tidak boleh tembus ke game
        panel.setElevation(12 * d);
        int pad = (int) (12 * d);
        panel.setPadding(pad, pad, pad, pad);

        View content = new MusicPanel(act, font)
                .host(this::hide, big -> size(big))
                .view();
        panel.addView(content, new FrameLayout.LayoutParams(-1, -1));

        FrameLayout.LayoutParams lp = new FrameLayout.LayoutParams(-2, -2, Gravity.TOP | Gravity.START);
        int m = (int) (10 * d);
        lp.setMargins(m, m, m, m);
        host.addView(panel, lp);
        size(false);
        setProgress(0f); // mulai transparan, lalu mengikuti gerakan menu samping
    }

    /** big = layar pencarian (lebih lebar dan tinggi), selain itu kartu pemutar kecil. */
    private void size(boolean big) {
        if (panel == null) return;
        DisplayMetrics dm = act.getResources().getDisplayMetrics();
        FrameLayout.LayoutParams lp = (FrameLayout.LayoutParams) panel.getLayoutParams();
        lp.width = big ? (int) (dm.widthPixels * 0.46f) : Math.max((int) (dm.widthPixels * 0.28f), (int) (210 * dm.density));
        lp.height = big ? (int) (dm.heightPixels * 0.94f) : ViewGroup.LayoutParams.WRAP_CONTENT;
        panel.setLayoutParams(lp);
    }

    /** f = 0..1: seberapa terbuka menu samping. Kartu meluncur masuk dari kiri sambil memudar. */
    public void setProgress(float f) {
        if (panel == null) return;
        f = Math.max(0f, Math.min(1f, f));
        float e = 1f - (1f - f) * (1f - f); // ease-out
        float d = act.getResources().getDisplayMetrics().density;
        panel.setAlpha(e);
        panel.setTranslationX(-(1f - e) * 48 * d);
        float sc = 0.94f + 0.06f * e;
        panel.setPivotX(0f);
        panel.setPivotY(0f);
        panel.setScaleX(sc);
        panel.setScaleY(sc);
    }

    public void hide() {
        final FrameLayout p = panel;
        if (p == null) return;
        panel = null;
        host.removeView(p);
    }
}
