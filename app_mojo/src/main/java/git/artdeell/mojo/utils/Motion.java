package git.artdeell.mojo.utils;

import android.view.animation.AccelerateInterpolator;
import android.view.animation.DecelerateInterpolator;
import android.view.animation.Interpolator;
import android.view.animation.OvershootInterpolator;
import java.util.HashMap;

/** Kurva dipakai ulang, Android tetap mengatur waktu dan pembatalan animasi. */
public final class Motion {
    private static final HashMap<Long, Interpolator> curves = new HashMap<>();

    private Motion() {}

    public static Interpolator accelerate(float factor) { return curve(0, factor); }
    public static Interpolator decelerate(float factor) { return curve(1, factor); }
    public static Interpolator bounce(float tension) { return curve(2, tension); }

    private static synchronized Interpolator curve(int kind, float factor) {
        long key = ((long) kind << 32) | (Float.floatToIntBits(factor) & 0xffffffffL);
        Interpolator value = curves.get(key);
        if (value != null) return value;
        float[] samples = RustCore.motionSamples(kind, factor);
        if (samples == null) {
            value = kind == 0 ? new AccelerateInterpolator(factor) : kind == 1
                    ? new DecelerateInterpolator(factor) : new OvershootInterpolator(factor);
        } else {
            value = t -> {
                if (t <= 0f) return 0f;
                if (t >= 1f) return 1f;
                float x = t * (samples.length - 1);
                int i = (int) x;
                return samples[i] + (samples[i + 1] - samples[i]) * (x - i);
            };
        }
        curves.put(key, value);
        return value;
    }
}
