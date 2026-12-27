package git.artdeell.mojo.utils;

import android.os.SystemClock;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewGroup;
import android.view.ViewTreeObserver;
import android.view.animation.Interpolator;
import android.widget.AbsListView;
import android.widget.Button;
import android.widget.CompoundButton;
import android.widget.ImageButton;
import android.widget.EditText;
import android.widget.ScrollView;

import androidx.recyclerview.widget.RecyclerView;

import git.artdeell.mojo.R;

/** Spring-like motion helpers shared by all launcher screens. */
public final class Fluid {
    private Fluid() {}

    // Underdamped spring response: lively at first, then settles smoothly without abrupt stops.
    public static Interpolator spring(float damping, float frequency) {
        final float zeta = Math.max(0.25f, Math.min(1f, damping));
        final float omega = Math.max(4f, Math.min(24f, frequency));
        final float wd = omega * (float) Math.sqrt(1 - zeta * zeta);
        final float a = zeta * omega;
        final float end = 1 - (float) (Math.exp(-a) * (Math.cos(wd) + a / wd * Math.sin(wd)));
        return t -> {
            if (t <= 0f) return 0f;
            if (t >= 1f) return 1f;
            double e = Math.exp(-a * t);
            return (float) ((1 - e * (Math.cos(wd * t) + a / wd * Math.sin(wd * t))) / end);
        };
    }

    public static Interpolator expressive() { return spring(.62f, 12f); }
    public static Interpolator pressIn() { return spring(.86f, 16f); }
    public static Interpolator pressOut() { return spring(.58f, 11f); }

    /** Mode Superlite: tanpa animasi. */
    private static boolean off(View view) {
        return false; // tidak ada mode Superlite di versi ini
    }

    /** Springy press feedback on every clickable view below root (and root itself). */
    public static void pressAll(View root) {
        if (root == null || off(root)) return;
        if (root.isClickable() && root.getTag(R.id.fluid_pressed) == null && isPressTarget(root)) {
            root.setTag(R.id.fluid_pressed, Boolean.TRUE);
            root.setOnTouchListener(Fluid::onPressTouch);
        }
        if (root instanceof ViewGroup && !(root instanceof RecyclerView)) {
            ViewGroup group = (ViewGroup) root;
            for (int i = 0; i < group.getChildCount(); i++) pressAll(group.getChildAt(i));
        }
    }

    /** Animasi membuka layar apa pun: isi muncul berurutan, baris daftar meluncur, tombol membal. */
    public static void screenIn(View root) {
        if (root == null || off(root)) return;
        pressButtons(root);
        if (root instanceof RecyclerView || root instanceof AbsListView) {
            rowsIn((ViewGroup) root);
            return;
        }
        if (root instanceof ViewGroup) enterContent((ViewGroup) root, new int[]{0});
        else enter(root, 0);
    }

    private static void enterContent(ViewGroup group, int[] index) {
        for (int i = 0; i < group.getChildCount(); i++) {
            View child = group.getChildAt(i);
            // garis/latar polos dan view yang sengaja transparan dibiarkan apa adanya
            if (child.getClass() == View.class || child.getVisibility() != View.VISIBLE || child.getAlpha() < 1f) continue;
            if (child instanceof RecyclerView || child instanceof AbsListView) {
                // daftarnya sendiri ikut dianimasikan, jadi tetap terlihat walau barisnya terlambat muncul
                enter(child, index[0]++);
                rowsIn((ViewGroup) child);
            } else if (child instanceof ScrollView && ((ScrollView) child).getChildCount() == 1
                    && ((ScrollView) child).getChildAt(0) instanceof ViewGroup) {
                enterContent((ViewGroup) ((ScrollView) child).getChildAt(0), index);
            } else if (group.getChildCount() == 1 && child instanceof ViewGroup) {
                enterContent((ViewGroup) child, index);
            } else {
                enter(child, index[0]++);
            }
        }
    }

    /** Baris daftar meluncur masuk, dijalankan setelah daftar selesai disusun. */
    public static void rowsIn(ViewGroup list) {
        if (list == null || off(list)) return;
        final long deadline = SystemClock.uptimeMillis() + 1000;
        list.getViewTreeObserver().addOnPreDrawListener(new ViewTreeObserver.OnPreDrawListener() {
            @Override
            public boolean onPreDraw() {
                // baris Settings bisa baru muncul beberapa frame kemudian: tunggu, jangan langsung menyerah
                if (list.getChildCount() == 0 && SystemClock.uptimeMillis() < deadline) {
                    list.postInvalidateOnAnimation();
                    return true;
                }
                if (list.getViewTreeObserver().isAlive()) list.getViewTreeObserver().removeOnPreDrawListener(this);
                for (int i = 0; i < list.getChildCount(); i++) itemIn(list.getChildAt(i), i);
                return true;
            }
        });
        list.invalidate();
    }

    /** Efek tekan hanya untuk tombol, supaya touch listener milik view lain tidak tertimpa. */
    public static void pressButtons(View root) {
        if (root == null || off(root)) return;
        if ((root instanceof Button && !(root instanceof CompoundButton)) || root instanceof ImageButton) {
            if (root.getTag(R.id.fluid_pressed) == null) {
                root.setTag(R.id.fluid_pressed, Boolean.TRUE);
                root.setOnTouchListener(Fluid::onPressTouch);
            }
        } else if (root instanceof ViewGroup && !(root instanceof RecyclerView)) {
            ViewGroup group = (ViewGroup) root;
            for (int i = 0; i < group.getChildCount(); i++) pressButtons(group.getChildAt(i));
        }
    }

    private static boolean isPressTarget(View view) {
        return !(view instanceof EditText || view instanceof AbsListView
                || view instanceof RecyclerView || view instanceof ScrollView);
    }

    private static boolean onPressTouch(View view, MotionEvent event) {
        switch (event.getActionMasked()) {
            case MotionEvent.ACTION_DOWN:
                view.animate().cancel();
                view.animate().scaleX(0.93f).scaleY(0.93f).setDuration(150)
                        .setInterpolator(pressIn()).start();
                break;
            case MotionEvent.ACTION_UP:
            case MotionEvent.ACTION_CANCEL:
                view.animate().cancel();
                view.animate().scaleX(1f).scaleY(1f).setDuration(520)
                        .setInterpolator(pressOut()).start();
                break;
            default:
                break;
        }
        return false;
    }

    /** Fade, slide up and spring into place after index * 60ms. */
    public static void enter(View view, int index) {
        if (view == null) return;
        if (off(view)) {
            settle(view);
            return;
        }
        float shift = 24f * view.getResources().getDisplayMetrics().density;
        view.animate().cancel();
        view.setAlpha(0f);
        view.setTranslationY(shift);
        view.setScaleX(0.94f);
        view.setScaleY(0.94f);
        view.animate().alpha(1f).translationY(0f).scaleX(1f).scaleY(1f)
                .setStartDelay(Math.min(index, 10) * 42L).setDuration(560)
                .setInterpolator(expressive()).start();
    }

    public static void stagger(View... views) {
        for (int i = 0; i < views.length; i++) enter(views[i], i);
    }

    /** Animates the children of a group one after another. */
    public static void staggerChildren(ViewGroup group, int firstIndex) {
        for (int i = 0; i < group.getChildCount(); i++) enter(group.getChildAt(i), firstIndex + i);
    }

    /** Entrance for list rows. */
    public static void itemIn(View view, int position) {
        if (off(view)) {
            settle(view);
            return;
        }
        float shift = 28f * view.getResources().getDisplayMetrics().density;
        view.animate().cancel();
        view.setAlpha(0f);
        view.setTranslationY(shift);
        view.animate().alpha(1f).translationY(0f).setStartDelay(Math.min(position, 8) * 28L)
                .setDuration(480).setInterpolator(expressive()).start();
    }

    /**
     * Puts a recycled list row back to its resting state. A row that was recycled halfway through
     * its entrance would otherwise stay transparent or shifted.
     */
    public static void settle(View view) {
        view.animate().cancel();
        view.setAlpha(1f);
        view.setTranslationY(0f);
    }

    /** Quick springy pulse, used when something becomes selected. */
    public static void pop(View view) {
        if (view == null || off(view)) return;
        view.animate().cancel();
        view.setScaleX(0.84f);
        view.setScaleY(0.84f);
        view.animate().scaleX(1f).scaleY(1f).setDuration(480)
                .setInterpolator(spring(.5f, 14f)).start();
    }

    /** Fades a view in or out and updates its visibility around the animation. */
    public static void fade(View view, boolean show) {
        if (view == null) return;
        view.animate().cancel();
        if (off(view)) {
            view.setAlpha(1f);
            view.setVisibility(show ? View.VISIBLE : View.GONE);
            return;
        }
        if (show) {
            if (view.getVisibility() != View.VISIBLE) view.setAlpha(0f);
            view.setVisibility(View.VISIBLE);
            view.animate().alpha(1f).setDuration(260).start();
        } else if (view.getVisibility() == View.VISIBLE) {
            view.animate().alpha(0f).setDuration(200).withEndAction(() -> view.setVisibility(View.GONE)).start();
        }
    }
}
