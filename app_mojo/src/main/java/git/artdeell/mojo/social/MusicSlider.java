package git.artdeell.mojo.social;

import android.content.Context;
import android.content.res.ColorStateList;
import android.graphics.drawable.GradientDrawable;
import android.view.View;
import android.widget.SeekBar;

import git.artdeell.mojo.utils.RustSlider;

/** Penggeser musik: digambar Rust bila tersedia, kalau tidak memakai SeekBar bawaan. */
final class MusicSlider {
    interface Listener {
        void onProgress(int progress, boolean fromUser);
        void onStart();
        void onStop(int progress);
    }

    final View view;
    private final SeekBar seek;
    private final RustSlider rust;

    MusicSlider(Context c, int max, int fill, int track, int thumbColor, int thumbPx, int padPx, Listener l) {
        RustSlider r = RustSlider.create(c, fill | 0xFF000000, track, thumbColor | 0xFF000000);
        if (r != null) {
            rust = r;
            seek = null;
            view = r;
            r.setMax(max);
            r.setListener(new RustSlider.Listener() {
                @Override public void onProgress(int p, boolean u) { l.onProgress(p, u); }
                @Override public void onStart() { l.onStart(); }
                @Override public void onStop(int p) { l.onStop(p); }
            });
            return;
        }
        rust = null;
        SeekBar sb = new SeekBar(c);
        sb.setMax(max);
        sb.setPadding(padPx, 0, padPx, 0);
        sb.setProgressTintList(ColorStateList.valueOf(fill));
        GradientDrawable thumb = new GradientDrawable();
        thumb.setShape(GradientDrawable.OVAL);
        thumb.setColor(thumbColor);
        thumb.setSize(thumbPx, thumbPx);
        sb.setThumb(thumb);
        sb.setSplitTrack(false);
        sb.setProgressBackgroundTintList(ColorStateList.valueOf(track));
        sb.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            @Override public void onProgressChanged(SeekBar s, int p, boolean u) { l.onProgress(p, u); }
            @Override public void onStartTrackingTouch(SeekBar s) { l.onStart(); }
            @Override public void onStopTrackingTouch(SeekBar s) { l.onStop(s.getProgress()); }
        });
        seek = sb;
        view = sb;
    }

    int getProgress() { return rust != null ? rust.getProgress() : seek.getProgress(); }

    void setProgress(int p) {
        if (rust != null) rust.setProgress(p);
        else seek.setProgress(p);
    }

    void setEnabled(boolean e) { view.setEnabled(e); }
}
