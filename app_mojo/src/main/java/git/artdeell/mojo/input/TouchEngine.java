package git.artdeell.mojo.input;

import android.view.MotionEvent;
import android.view.View;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.util.Arrays;
import java.util.List;

import git.artdeell.mojo.input.buttons.ControlInterface;
import git.artdeell.mojo.utils.RustCore;

/** UI-thread state for split Android touch streams. Pointer IDs range from 0 to 31. */
final class TouchEngine {
    private final View[] sources = new View[32];
    private final ControlInterface[] held = new ControlInterface[32];
    private final ControlInterface[] pending = new ControlInterface[32];
    private final int[] ids = new int[32];
    // Native records are (float x, float y, int result).
    private final ByteBuffer points = ByteBuffer.allocateDirect(32 * 12).order(ByteOrder.nativeOrder());
    private ControlInterface[] buttons = new ControlInterface[0];
    private ByteBuffer bounds;
    private int count;
    private boolean nativeEnabled = RustCore.available;

    void rebuild(List<ControlInterface> controls) {
        if (buttons.length < controls.size()) {
            buttons = new ControlInterface[controls.size()];
            bounds = ByteBuffer.allocateDirect(buttons.length * 16).order(ByteOrder.nativeOrder());
        }
        Arrays.fill(buttons, null);
        count = 0;
        if (bounds == null) return;
        bounds.clear();
        for (int i = 0; i < controls.size(); i++) {
            ControlInterface button = controls.get(i);
            View view = button.getControlView();
            if (!button.getProperties().isSwipeable || view.getVisibility() != View.VISIBLE) continue;
            buttons[count++] = button;
            bounds.putFloat(view.getLeft()).putFloat(view.getTop())
                    .putFloat(view.getRight()).putFloat(view.getBottom());
        }
    }

    private static boolean contains(View v, float x, float y) {
        return v.getVisibility() == View.VISIBLE && x > v.getLeft() && x < v.getRight()
                && y > v.getTop() && y < v.getBottom();
    }

    private boolean resolve(int fingers) {
        if (nativeEnabled && count > 0) {
            try {
                nativeEnabled = RustCore.touchBatch(bounds, count, points, fingers);
                return nativeEnabled;
            } catch (UnsatisfiedLinkError olderLibrary) {
                nativeEnabled = false;
            }
        }
        return false;
    }

    private ControlInterface target(int offset, boolean resolved) {
        if (resolved) {
            int index = points.getInt(offset + 8);
            if (index == -1) return null;
            if (index >= 0 && index < count && buttons[index].getControlView().getVisibility() == View.VISIBLE)
                return buttons[index];
        }
        float x = points.getFloat(offset), y = points.getFloat(offset + 4);
        for (int i = 0; i < count; i++) {
            if (contains(buttons[i].getControlView(), x, y)) return buttons[i];
        }
        return null;
    }

    private static boolean isHeld(ControlInterface[] targets, ControlInterface button, int limit) {
        for (int i = 0; i < limit; i++) if (targets[i] == button) return true;
        return false;
    }

    private void change(int id, ControlInterface next) {
        ControlInterface previous = held[id];
        if (previous == next) return;
        held[id] = null;
        if (previous != null && !isHeld(held, previous, held.length)) previous.handleReleased();
        boolean press = next != null && !isHeld(held, next, held.length);
        held[id] = next;
        if (press) next.handlePressed();
    }

    // A simultaneous swap between fingers must not release and re-press either key.
    private void commitMove() {
        for (int i = 0; i < held.length; i++) {
            ControlInterface old = held[i];
            if (old != null && old != pending[i] && !isHeld(held, old, i)
                    && !isHeld(pending, old, pending.length)) old.handleReleased();
        }
        for (int i = 0; i < held.length; i++) {
            ControlInterface next = pending[i];
            if (next != null && next != held[i] && !isHeld(pending, next, i)
                    && !isHeld(held, next, held.length)) next.handlePressed();
        }
        System.arraycopy(pending, 0, held, 0, held.length);
        Arrays.fill(pending, null);
    }

    void cancel(View source) {
        for (int id = 0; id < sources.length; id++) {
            if (source == null || sources[id] == source) {
                sources[id] = null;
                change(id, null);
            }
        }
    }

    void dispatch(View source, MotionEvent event) {
        int action = event.getActionMasked();
        if (action == MotionEvent.ACTION_CANCEL || action == MotionEvent.ACTION_UP) {
            cancel(source);
            return;
        }
        int index = event.getActionIndex();
        if (action == MotionEvent.ACTION_POINTER_UP) {
            int id = event.getPointerId(index);
            sources[id] = null;
            change(id, null);
            return;
        }
        boolean move = action == MotionEvent.ACTION_MOVE;
        if (!move && action != MotionEvent.ACTION_DOWN && action != MotionEvent.ACTION_POINTER_DOWN) return;
        float left = source.getX(), top = source.getY();
        int end = move ? event.getPointerCount() : index + 1;
        int fingers = 0;
        for (int i = move ? 0 : index; i < end; i++) {
            int id = event.getPointerId(i);
            sources[id] = source;
            float x = event.getX(i) + left, y = event.getY(i) + top;
            if (held[id] != null && contains(held[id].getControlView(), x, y)) continue;
            ids[fingers] = id;
            points.putFloat(fingers * 12, x).putFloat(fingers * 12 + 4, y);
            fingers++;
        }
        if (fingers == 0) return;
        boolean resolved = resolve(fingers);
        boolean batch = false;
        for (int i = 0; i < fingers; i++) {
            int id = ids[i];
            ControlInterface next = target(i * 12, resolved);
            if (next == held[id]) continue;
            if (fingers > 1) {
                if (!batch) System.arraycopy(held, 0, pending, 0, held.length);
                batch = true;
                pending[id] = next;
            } else {
                change(id, next);
            }
        }
        if (batch) commitMove();
    }
}
