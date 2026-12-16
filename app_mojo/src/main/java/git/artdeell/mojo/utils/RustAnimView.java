package git.artdeell.mojo.utils;

import android.content.Context;
import android.graphics.SurfaceTexture;
import android.view.Surface;
import android.view.TextureView;
import android.view.View;

/**
 * Animasi kecil yang digambar oleh Rust (putaran loading, equalizer musik) langsung ke permukaan view ini.
 * Pakai {@link #create}: hasilnya null kalau Rust tidak tersedia, sehingga pemanggil memakai widget biasa.
 * Gambar berhenti otomatis saat view tidak terlihat dan dilepas saat permukaan dihancurkan.
 */
public final class RustAnimView extends TextureView implements TextureView.SurfaceTextureListener {
    public static final int SPINNER = 0;
    public static final int EQUALIZER = 1;
    public static final int BAR = 2;
    public static final int SLIDER = 3;
    /** Monitor FPS: teks putih ber-outline hitam, latar transparan. */
    public static final int FPS = 4;

    private final int mode;
    private final int argb;
    private Surface surface;
    private long handle;
    private int raw;
    private int track, thumb;
    private boolean pressedStyle, hasStyle;

    public static RustAnimView create(Context c, int mode, int argb) {
        if (!RustCore.available) return null;
        return new RustAnimView(c, mode, argb);
    }

    private RustAnimView(Context c, int mode, int argb) {
        super(c);
        this.mode = mode;
        this.argb = argb;
        setOpaque(false);
        setSurfaceTextureListener(this);
    }

    /** 0..1, dipakai equalizer (0 = diam, 1 = bergerak penuh) dan bar (persen terisi). */
    public void setLevel(float l) {
        setRaw(Math.round(Math.max(0f, Math.min(1f, l)) * 1000f));
    }

    /** Bar progres: 0..100 = persen, negatif = indeterminate. */
    public void setPercent(int percent) {
        setRaw(percent < 0 ? -1 : Math.min(100, percent) * 10);
    }

    /** Penggeser: warna jalur, warna jempol, dan apakah jempol sedang ditekan (membesar). */
    public void setStyle(int trackArgb, int thumbArgb, boolean pressed) {
        track = trackArgb;
        thumb = thumbArgb;
        pressedStyle = pressed;
        hasStyle = true;
        if (handle != 0) RustCore.uiSetStyle(handle, track, thumb, pressed);
    }

    private void setRaw(int r) {
        raw = r;
        if (handle != 0) RustCore.uiSetLevel(handle, raw);
    }

    private void stop() {
        if (handle != 0) {
            RustCore.uiStop(handle);
            handle = 0;
        }
        if (surface != null) {
            surface.release();
            surface = null;
        }
    }

    @Override
    public void onSurfaceTextureAvailable(SurfaceTexture st, int w, int h) {
        stop();
        surface = new Surface(st);
        handle = RustCore.uiStart(surface, mode, argb);
        if (handle == 0) {
            surface.release();
            surface = null;
            return;
        }
        RustCore.uiSetLevel(handle, raw);
        if (hasStyle) RustCore.uiSetStyle(handle, track, thumb, pressedStyle);
        RustCore.uiSetVisible(handle, isShown());
    }

    @Override
    public void onSurfaceTextureSizeChanged(SurfaceTexture st, int w, int h) {}

    @Override
    public boolean onSurfaceTextureDestroyed(SurfaceTexture st) {
        stop();
        return true;
    }

    @Override
    public void onSurfaceTextureUpdated(SurfaceTexture st) {}

    @Override
    protected void onVisibilityChanged(View changed, int visibility) {
        super.onVisibilityChanged(changed, visibility);
        if (handle != 0) RustCore.uiSetVisible(handle, isShown());
    }

    @Override
    protected void onWindowVisibilityChanged(int visibility) {
        super.onWindowVisibilityChanged(visibility);
        if (handle != 0) RustCore.uiSetVisible(handle, isShown());
    }

    @Override
    protected void onDetachedFromWindow() {
        super.onDetachedFromWindow();
        if (handle != 0) RustCore.uiSetVisible(handle, false);
    }
}
