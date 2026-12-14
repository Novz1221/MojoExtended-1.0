package git.artdeell.mojo.utils;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.drawable.BitmapDrawable;
import android.graphics.drawable.Drawable;

/** Bentuk dasar yang dirender Rust ke Bitmap. Mengembalikan null kalau Rust tidak tersedia (pakai drawable biasa). */
public final class RustShapes {
    private RustShapes() {}

    /** Lingkaran anti-alias berwarna `argb`, ukuran `sizePx` (diskalakan mengikuti ukuran view). */
    public static Drawable circle(Context c, int sizePx, int argb) {
        int[] px = RustCore.circlePixels(Math.max(2, Math.min(512, sizePx)), argb);
        if (px == null) return null;
        int n = (int) Math.round(Math.sqrt(px.length));
        if (n * n != px.length) return null;
        Bitmap bmp = Bitmap.createBitmap(px, n, n, Bitmap.Config.ARGB_8888);
        BitmapDrawable d = new BitmapDrawable(c.getResources(), bmp);
        d.setFilterBitmap(true);
        d.setAntiAlias(true);
        return d;
    }
}
