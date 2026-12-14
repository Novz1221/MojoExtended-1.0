package git.artdeell.mojo.utils;

import android.content.Context;
import android.os.Bundle;
import android.view.KeyEvent;
import android.view.MotionEvent;
import android.view.accessibility.AccessibilityNodeInfo;
import android.widget.FrameLayout;

/**
 * Penggeser yang digambar Rust (jalur, isi, jempol). Sentuhan, keyboard dan aksesibilitas ditangani di sini
 * (Java), jadi perilakunya setara SeekBar. Pakai {@link #create}; null kalau Rust tidak tersedia.
 */
public final class RustSlider extends FrameLayout {
    public interface Listener {
        void onProgress(int progress, boolean fromUser);
        void onStart();
        void onStop(int progress);
    }

    private final RustAnimView canvas;
    private final int fill, track, thumb;
    private int max = 100, progress;
    private boolean dragging;
    private Listener listener;

    public static RustSlider create(Context c, int fill, int track, int thumb) {
        RustAnimView v = RustAnimView.create(c, RustAnimView.SLIDER, fill);
        return v == null ? null : new RustSlider(c, v, fill, track, thumb);
    }

    private RustSlider(Context c, RustAnimView v, int fill, int track, int thumb) {
        super(c);
        this.canvas = v;
        this.fill = fill;
        this.track = track;
        this.thumb = thumb;
        addView(v, new LayoutParams(-1, -1));
        setFocusable(true);
        setClickable(true);
        applyStyle();
        canvas.setLevel(0f);
    }

    public void setListener(Listener l) { listener = l; }

    public void setMax(int m) {
        max = Math.max(1, m);
        setProgress(progress);
    }

    public int getProgress() { return progress; }

    public void setProgress(int p) {
        progress = Math.max(0, Math.min(max, p));
        canvas.setLevel(progress / (float) max);
    }

    @Override
    public void setEnabled(boolean e) {
        super.setEnabled(e);
        if (!e) dragging = false;
        applyStyle();
    }

    private void applyStyle() {
        int t = isEnabled() ? thumb : (thumb & 0x00FFFFFF) | 0x66000000;
        canvas.setStyle(track, t, dragging && isEnabled());
    }

    /** Margin kiri/kanan sama dengan yang dipakai Rust (jempol terbesar). */
    private float inset() {
        return getHeight() * 0.27f * 1.35f;
    }

    private void fromTouch(float x, boolean notify) {
        float in = inset();
        float len = getWidth() - 2 * in;
        if (len <= 1f) return;
        int p = Math.round(Math.max(0f, Math.min(1f, (x - in) / len)) * max);
        boolean changed = p != progress;
        setProgress(p);
        if (notify && listener != null && changed) listener.onProgress(progress, true);
    }

    @Override
    public boolean onTouchEvent(MotionEvent e) {
        if (!isEnabled()) return false;
        switch (e.getActionMasked()) {
            case MotionEvent.ACTION_DOWN:
                if (getParent() != null) getParent().requestDisallowInterceptTouchEvent(true);
                dragging = true;
                applyStyle();
                if (listener != null) listener.onStart();
                fromTouch(e.getX(), true);
                return true;
            case MotionEvent.ACTION_MOVE:
                if (dragging) fromTouch(e.getX(), true);
                return true;
            case MotionEvent.ACTION_UP:
            case MotionEvent.ACTION_CANCEL:
                if (!dragging) return true;
                if (e.getActionMasked() == MotionEvent.ACTION_UP) fromTouch(e.getX(), true);
                dragging = false;
                applyStyle();
                if (listener != null) listener.onStop(progress);
                return true;
            default:
                return true;
        }
    }

    private void step(int delta) {
        if (!isEnabled()) return;
        int before = progress;
        if (listener != null) listener.onStart();
        setProgress(progress + delta);
        if (listener != null) {
            if (progress != before) listener.onProgress(progress, true);
            listener.onStop(progress);
        }
    }

    @Override
    public boolean onKeyDown(int keyCode, KeyEvent event) {
        int s = Math.max(1, max / 20);
        if (keyCode == KeyEvent.KEYCODE_DPAD_LEFT) { step(-s); return true; }
        if (keyCode == KeyEvent.KEYCODE_DPAD_RIGHT) { step(s); return true; }
        return super.onKeyDown(keyCode, event);
    }

    // ---- aksesibilitas: berperilaku seperti SeekBar
    @Override
    public CharSequence getAccessibilityClassName() {
        return android.widget.SeekBar.class.getName();
    }

    @Override
    public void onInitializeAccessibilityNodeInfo(AccessibilityNodeInfo info) {
        super.onInitializeAccessibilityNodeInfo(info);
        info.setRangeInfo(AccessibilityNodeInfo.RangeInfo.obtain(AccessibilityNodeInfo.RangeInfo.RANGE_TYPE_INT, 0, max, progress));
        if (isEnabled()) {
            info.addAction(AccessibilityNodeInfo.AccessibilityAction.ACTION_SET_PROGRESS);
            if (progress > 0) info.addAction(AccessibilityNodeInfo.AccessibilityAction.ACTION_SCROLL_BACKWARD);
            if (progress < max) info.addAction(AccessibilityNodeInfo.AccessibilityAction.ACTION_SCROLL_FORWARD);
        }
    }

    @Override
    public boolean performAccessibilityAction(int action, Bundle args) {
        if (super.performAccessibilityAction(action, args)) return true;
        if (!isEnabled()) return false;
        int s = Math.max(1, max / 20);
        if (action == AccessibilityNodeInfo.ACTION_SCROLL_FORWARD) { step(s); return true; }
        if (action == AccessibilityNodeInfo.ACTION_SCROLL_BACKWARD) { step(-s); return true; }
        if (action == android.R.id.accessibilityActionSetProgress && args != null) {
            float v = args.getFloat(AccessibilityNodeInfo.ACTION_ARGUMENT_PROGRESS_VALUE, Float.NaN);
            if (Float.isNaN(v)) return false;
            int before = progress;
            if (listener != null) listener.onStart();
            setProgress(Math.round(v));
            if (listener != null) {
                if (progress != before) listener.onProgress(progress, true);
                listener.onStop(progress);
            }
            return true;
        }
        return false;
    }
}
