package com.kdt.mcgui;

import android.content.Context;
import android.graphics.Color;
import android.graphics.Typeface;
import android.view.Gravity;
import android.view.View;
import android.widget.FrameLayout;
import android.widget.TextView;

import androidx.core.content.ContextCompat;

import git.artdeell.mojo.R;
import git.artdeell.mojo.utils.RustAnimView;

/**
 * Satu baris progres: bar yang digambar Rust + teks di atasnya. Kalau Rust tidak tersedia, memakai
 * {@link TextProgressBar} lama. Tampilan sama: latar warna aplikasi, isi warna tombol.
 */
final class ProgressRow {
    final View view;
    private final TextProgressBar legacy;
    private final RustAnimView bar;
    private final TextView text;

    ProgressRow(Context c, int textPaddingPx) {
        RustAnimView b = RustAnimView.create(c, RustAnimView.BAR, ContextCompat.getColor(c, R.color.minebutton_color) | 0xFF000000);
        if (b == null) {
            legacy = new TextProgressBar(c);
            legacy.setTextPadding(textPaddingPx);
            bar = null;
            text = null;
            view = legacy;
            return;
        }
        legacy = null;
        bar = b;
        FrameLayout f = new FrameLayout(c);
        f.setBackgroundColor(ContextCompat.getColor(c, R.color.background_app));
        f.addView(b, new FrameLayout.LayoutParams(-1, -1));
        text = new TextView(c);
        text.setTextColor(Color.WHITE);
        text.setTypeface(Typeface.DEFAULT_BOLD);
        text.setSingleLine(true);
        text.setGravity(Gravity.CENTER_VERTICAL);
        text.setPadding(textPaddingPx, 0, textPaddingPx, 0);
        text.setIncludeFontPadding(false);
        f.addView(text, new FrameLayout.LayoutParams(-1, -1));
        // ukuran teks mengikuti tinggi baris, seperti TextProgressBar (55% tinggi)
        f.addOnLayoutChangeListener((v, l, t, r, bt, ol, ot, or, ob) ->
                text.setTextSize(android.util.TypedValue.COMPLEX_UNIT_PX, (bt - t) * 0.55f));
        view = f;
    }

    void setProgress(int percent) {
        if (legacy != null) legacy.setProgress(percent);
        else bar.setPercent(percent);
    }

    void setText(String s) {
        if (legacy != null) legacy.setText(s);
        else text.setText(s);
    }
}
