package git.artdeell.mojo.game;

import static git.artdeell.mojo.CallbackBridge.windowRate;
import static git.artdeell.mojo.game.GameActivity.touchCharInput;
import static git.artdeell.mojo.utils.MCOptionUtils.getMcScale;
import static git.artdeell.mojo.CallbackBridge.sendMouseButton;
import static git.artdeell.mojo.CallbackBridge.windowHeight;
import static git.artdeell.mojo.CallbackBridge.windowWidth;

import android.annotation.SuppressLint;
import android.app.Activity;
import android.content.Context;
import android.os.Build;
import android.util.AttributeSet;
import android.util.Log;
import android.view.Display;
import android.view.Gravity;
import android.hardware.display.DisplayManager;
import git.artdeell.mojo.utils.RustCore;
import android.view.InputDevice;
import android.view.KeyEvent;
import android.view.MotionEvent;
import android.view.Surface;
import android.view.View;
import android.widget.FrameLayout;

import androidx.annotation.RequiresApi;

import git.artdeell.mojo.CallbackBridge;
import git.artdeell.mojo.Tools;
import git.artdeell.mojo.input.ControlLayout;
import git.artdeell.mojo.input.gamepad.Gamepad;
import git.artdeell.mojo.input.mouse.AndroidPointerCapture;
import git.artdeell.mojo.game.platform.input.PlatformGrabListener;
import git.artdeell.mojo.game.platform.Platform;

import git.artdeell.mojo.prefs.LauncherPreferences;
import git.artdeell.mojo.game.render.SurfaceProvider;
import git.artdeell.mojo.game.render.SurfaceViewSurfaceProvider;
import git.artdeell.mojo.game.render.TextureViewSurfaceProvider;
import git.artdeell.mojo.utils.MCOptionUtils;
import git.artdeell.mojo.utils.RustAnimView;

import git.artdeell.mojo.R;
import git.artdeell.mojoexec.MojoExec;

import static git.artdeell.mojo.game.platform.Platform.PLATFORM;

/**
 * Class dealing with showing minecraft surface and taking inputs to dispatch them to minecraft
 */
public class GameView extends FrameLayout implements PlatformGrabListener, SurfaceProvider.SurfaceCallback {

    /* Sensitivity, adjusted according to screen size */
    private final double mSensitivityFactor = (1.4 * (1080f/ Tools.getDisplayMetrics((Activity) getContext()).heightPixels));

    private final SurfaceProvider mSurfaceProvider = LauncherPreferences.PREF_USE_ALTERNATE_SURFACE ? new SurfaceViewSurfaceProvider() : new TextureViewSurfaceProvider();
    private boolean mRefreshOnly = true;
    /* Surface ready listener, used by the activity to launch minecraft */
    SurfaceReadyListener mSurfaceReadyListener = null;
    final Object mSurfaceReadyListenerLock = new Object();
    /* View holding the surface, either a SurfaceView or a TextureView */
    View mSurface;
    GameCursorView mCursorView;

    private final InGameEventProcessor mIngameProcessor = new InGameEventProcessor(this, mSensitivityFactor);
    private final InGUIEventProcessor mInGUIProcessor = new InGUIEventProcessor(this);
    private TouchEventProcessor mCurrentTouchProcessor = mInGUIProcessor;
    private AndroidPointerCapture mPointerCapture;
    private boolean mLastGrabState = false;
    double cursorRatioX = 0;
    double cursorRatioY = 0;

    /** Monitor FPS yang digambar Rust; bisa null kalau pustaka Rust tidak tersedia. */
    private final RustAnimView fpsView;

    public GameView(Context context) {
        this(context, null);
    }

    public GameView(Context context, AttributeSet attributeSet) {
        super(context, attributeSet);
        setFocusable(true);
        setFocusableInTouchMode(true);
        Platform.addGrabListener(this);
        fpsView = RustAnimView.create(getContext(), RustAnimView.FPS, 0xFFFFFFFF);
    }

    /** Tampilkan/sembunyikan monitor FPS dari quick settings. */
    public void setFpsVisible(boolean visible) {
        if (fpsView != null) fpsView.setVisibility(visible ? View.VISIBLE : View.GONE);
    }

    /** Terapkan ukuran dan posisi overlay FPS dari preferensi. */
    public void updateFpsOverlay() {
        if (fpsView == null) return;
        float density = getResources().getDisplayMetrics().density;
        int scale = LauncherPreferences.PREF_FPS_SIZE == 0 ? 75
                : LauncherPreferences.PREF_FPS_SIZE == 2 ? 140 : 100;
        LayoutParams params = new LayoutParams(
                Math.round(96 * scale * density / 100f),
                Math.round(28 * scale * density / 100f),
                fpsGravity(LauncherPreferences.PREF_FPS_POS));
        int margin = Math.round(8 * density);
        params.leftMargin = margin;
        params.topMargin = margin;
        params.rightMargin = margin;
        params.bottomMargin = margin;
        fpsView.setLayoutParams(params);
    }

    private static int fpsGravity(int position) {
        switch (position) {
            case 0: return Gravity.BOTTOM | Gravity.LEFT;
            case 1: return Gravity.TOP | Gravity.LEFT;
            case 2: return Gravity.TOP | Gravity.RIGHT;
            case 3: return Gravity.BOTTOM | Gravity.RIGHT;
            case 4: return Gravity.TOP | Gravity.CENTER_HORIZONTAL;
            default: return Gravity.BOTTOM | Gravity.CENTER_HORIZONTAL;
        }
    }

    // This is required to actually get the CursorView object
    @Override
    public void onFinishInflate(){
        super.onFinishInflate();
        mCursorView = findViewById(R.id.main_cursorview);
        Platform.setCursorImplementor(mCursorView);
    }

    @RequiresApi(api = Build.VERSION_CODES.O)
    private void setUpPointerCapture() {
        if(mPointerCapture != null) mPointerCapture.detach();
        mPointerCapture = new AndroidPointerCapture(mCursorView, this);
    }

    /** Initialize the view and all its settings
     * @param isAlreadyRunning set to true to tell the view that the game is already running
     *                         (only updates the window without calling the start listener)
     */
    public void start(boolean isAlreadyRunning) {
        if (Tools.isAndroid8OrHigher()) setUpPointerCapture();
        mInGUIProcessor.setAbstractTouchpad(mCursorView);
        mRefreshOnly = isAlreadyRunning;
        mSurface = mSurfaceProvider.create(getContext(), this);
        this.addView(mSurface);
        if (fpsView != null && fpsView.getParent() == null) {
            addView(fpsView, new LayoutParams(1, 1));
            fpsView.setClickable(false);
            fpsView.setVisibility(LauncherPreferences.PREF_SHOW_FPS ? View.VISIBLE : View.GONE);
            updateFpsOverlay();
        }
        this.mCursorView.bringToFront();
        if (fpsView != null) fpsView.bringToFront();
        this.requestFocus();
    }

    /**
     * The touch event for both grabbed an non-grabbed mouse state on the touch screen
     * Does not cover the virtual mouse touchpad
     */
    @Override
    @SuppressWarnings("accessibility")
    public boolean onTouchEvent(MotionEvent e) {
        // Kinda need to send this back to the layout
        if(((ControlLayout)getParent()).getModifiable()) return false;
        // Looking for a mouse to handle, won't have an effect if no mouse exists.
        for (int i = 0; i < e.getPointerCount(); i++) {
            int toolType = e.getToolType(i);
            if(toolType == MotionEvent.TOOL_TYPE_MOUSE) {
                if(Tools.isAndroid8OrHigher() &&
                        mPointerCapture != null) {
                    mPointerCapture.handleAutomaticCapture();
                    return true;
                }
            }else if(toolType != MotionEvent.TOOL_TYPE_STYLUS) continue;

            // Mouse found
            // Avoid going through the JNI each time.
            if(Platform.isGrabbing()) return false;
            Platform.cursorX = e.getX(i) / cursorRatioX;
            Platform.cursorY = e.getY(i) / cursorRatioY;
            Platform.sendCursorPosition();
            return true; //mouse event handled successfully
        }
        if (mIngameProcessor == null || mInGUIProcessor == null) return true;
        boolean ret = mCurrentTouchProcessor.processTouchEvent(e);
        // Keep cursor on screen if panning with IME inset
        if(LauncherPreferences.PREF_KEYBOARD_AUTOPANNING && GameActivity.mImeHeight > 0){
            int translationY = Tools.getTranslationFromCursorY(
                    (int) (Platform.cursorY * cursorRatioY + 100),
                    getHeight(),
                    GameActivity.mImeHeight,
                    0
            );
            // If the view was force panned (KeyboardPan keycode) apply an animation instead of immediate override
            // This fixes weird jumps when the user moves the cursor first time after pressing that keycode
            if(GameActivity.mForcedPanningHeight != 0) {
                mSurface.animate().setDuration(100).translationY(-translationY).start();
                mCursorView.animate().setDuration(100).translationY(-translationY).start();
                GameActivity.mForcedPanningHeight = 0;
            } else {
                mSurface.setTranslationY(-translationY);
                mCursorView.setTranslationY(-translationY);
            }
        }
        return ret;
    }

    /**
     * The event for mouse/joystick movements.
     * Note that the mouse motion here is a fallback in case if AndroidPointerCapture has not
     * grabbed the mouse yet (or if it's not supported)
     */
    @SuppressLint("NewApi")
    @Override
    public boolean dispatchGenericMotionEvent(MotionEvent event) {
        int mouseCursorIndex = -1;

        if(Gamepad.isGamepadEvent(event)){
            if(Platform.getPlatformGamepad() == null)
                Platform.createGenericGamepad(event.getDevice(), mCursorView);
            Platform.getPlatformGamepad().sendMotionEvent(event);
            return true;
        }

        for(int i = 0; i < event.getPointerCount(); i++) {
            if(event.getToolType(i) != MotionEvent.TOOL_TYPE_MOUSE && event.getToolType(i) != MotionEvent.TOOL_TYPE_STYLUS ) continue;
            // Mouse found
            mouseCursorIndex = i;
            break;
        }
        if(mouseCursorIndex == -1) return false; // we cant consoom that, theres no mice!

        switch(event.getActionMasked()) {
            case MotionEvent.ACTION_HOVER_MOVE:
                Platform.cursorX = event.getX(mouseCursorIndex) / cursorRatioX;
                Platform.cursorY = event.getY(mouseCursorIndex) / cursorRatioY;
                Platform.sendCursorPosition();
                return true;
            case MotionEvent.ACTION_SCROLL:
                CallbackBridge.sendScroll(event.getAxisValue(MotionEvent.AXIS_HSCROLL), event.getAxisValue(MotionEvent.AXIS_VSCROLL));
                return true;
            case MotionEvent.ACTION_BUTTON_PRESS: sendMouseButton(event.getActionButton(),true); return true;
            case MotionEvent.ACTION_BUTTON_RELEASE: sendMouseButton(event.getActionButton(),false); return true;
            default:
                return false;
        }
    }

    /** The event for keyboard/ gamepad button inputs */
    public boolean processKeyEvent(KeyEvent event) {
        //Log.i("KeyEvent", event.toString());

        //Filtering useless events by order of probability
        int eventKeycode = event.getKeyCode();
        if(eventKeycode == KeyEvent.KEYCODE_UNKNOWN) return true;
        if(eventKeycode == KeyEvent.KEYCODE_VOLUME_DOWN) return false;
        if(eventKeycode == KeyEvent.KEYCODE_VOLUME_UP) return false;
        if(event.getRepeatCount() != 0) return true;
        int action = event.getAction();
        if(action == KeyEvent.ACTION_MULTIPLE) return true;
        // Ignore the cancelled up events. They occur when the user switches layouts.
        // In accordance with https://developer.android.com/reference/android/view/KeyEvent#FLAG_CANCELED
        if(action == KeyEvent.ACTION_UP &&
                (event.getFlags() & KeyEvent.FLAG_CANCELED) != 0) return true;

        //Sometimes, key events comes from SOME keys of the software keyboard
        //Even weirder, is is unknown why a key or another is selected to trigger a keyEvent
        if((event.getFlags() & KeyEvent.FLAG_SOFT_KEYBOARD) == KeyEvent.FLAG_SOFT_KEYBOARD){
            if(eventKeycode == KeyEvent.KEYCODE_ENTER) return true; //We already listen to it.
            touchCharInput.dispatchKeyEvent(event);
            return true;
        }

        //Sometimes, key events may come from the mouse
        if(event.getDevice() != null
                && ( (event.getSource() & InputDevice.SOURCE_MOUSE_RELATIVE) == InputDevice.SOURCE_MOUSE_RELATIVE
                ||   (event.getSource() & InputDevice.SOURCE_MOUSE) == InputDevice.SOURCE_MOUSE)  ){

            if(eventKeycode == KeyEvent.KEYCODE_BACK){
                sendMouseButton(MotionEvent.BUTTON_SECONDARY, event.getAction() == KeyEvent.ACTION_DOWN);
                return true;
            }
        }

        if(Gamepad.isGamepadEvent(event)){
            if(Platform.getPlatformGamepad() == null)
                Platform.createGenericGamepad(event.getDevice(), mCursorView);
            Platform.getPlatformGamepad().sendKeyEvent(event);
            return true;
        }

        CallbackBridge.setModifiers(event);
        char codepoint = action == KeyEvent.ACTION_DOWN ? (char) event.getUnicodeChar(event.getMetaState()) : 0;
        if(PLATFORM.sendKeyEvent(eventKeycode, action == KeyEvent.ACTION_DOWN ? 1 : 0, CallbackBridge.getCurrentMods(), codepoint))
            return true;

        // Some events will be generated an infinite number of times when no consumed
        return (event.getFlags() & KeyEvent.FLAG_FALLBACK) == KeyEvent.FLAG_FALLBACK;
    }

    private int appliedWidth, appliedHeight;
    private final DisplayManager.DisplayListener displayListener = new DisplayManager.DisplayListener() {
        @Override public void onDisplayAdded(int id) {}
        @Override public void onDisplayRemoved(int id) {}
        @Override public void onDisplayChanged(int id) {
            Display display = getDisplay();
            if (display != null && display.getDisplayId() == id && display.getRefreshRate() != appliedRate)
                refreshSize();
        }
    };
    private DisplayManager pacingDisplayManager;
    private float appliedRate;
    private boolean refreshPending;
    private final Runnable deferredRefresh = () -> {
        refreshPending = false;
        refreshSize();
    };

    /** Called when the size need to be set at any point during the surface lifecycle **/
    public void refreshSize(){
        refreshSize(false);
    }

    /** Same as refreshSize, but allows you to force an immediate size update **/
    public void refreshSize(boolean immediate) {
        if(isInLayout() && !immediate) {
            if (!refreshPending) refreshPending = post(deferredRefresh);
            return;
        }
        // Use the width and height of the View instead of display dimensions to avoid
        // getting squiched/stretched due to inconsistencies between the layout and
        // screen dimensions.
        int newWidth = Tools.getDisplayFriendlyRes(getWidth(), LauncherPreferences.PREF_SCALE_FACTOR);
        int newHeight = Tools.getDisplayFriendlyRes(getHeight(), LauncherPreferences.PREF_SCALE_FACTOR);
        if (newHeight < 1 || newWidth < 1) {
            Log.e("MGLSurface", String.format("Impossible resolution : %dx%d", newWidth, newHeight));
            return;
        }
        windowWidth = newWidth;
        windowHeight = newHeight;

        // Update cursor ratio values
        // Mouse events are sent in the full view coordinate space, the game accepts them only in the window space
        this.cursorRatioX = (double) getWidth() / windowWidth;
        this.cursorRatioY = (double) getHeight() / windowHeight;

        if(mSurface == null){
            Log.w("MGLSurface", "Attempt to refresh size on null surface");
            return;
        }
        Display current = mSurface.getDisplay();
        // Default to 60Hz update rate if we can't fetch Display object
        windowRate = current != null ? current.getRefreshRate() : 60f;
        boolean resize = immediate || appliedWidth != newWidth || appliedHeight != newHeight;
        if (!resize && appliedRate == windowRate) return;
        appliedWidth = newWidth;
        appliedHeight = newHeight;
        appliedRate = windowRate;
        RustCore.configurePacing(LauncherPreferences.PREF_PACING_FPS, appliedRate);
        MojoExec.setDisplayParams(newWidth, newHeight, appliedRate);
        if (resize) mSurfaceProvider.updateSize(newWidth, newHeight);
        else onSurfaceResized(); // SDL also needs refresh-rate-only changes.
    }

    private void realStart(){
        // Initial size set. Request immedate refresh, otherwise the initial width and height for the game
        // may be broken/unknown.
        refreshSize(true);

        //Load Minecraft options:
        MCOptionUtils.set("fullscreen", "false");
        if ("0.5d".equals(MCOptionUtils.get("textBackgroundOpacity"))) {
            MCOptionUtils.set("textBackgroundOpacity", "0.5");
        }
        MCOptionUtils.set("overrideWidth", String.valueOf(windowWidth));
        MCOptionUtils.set("overrideHeight", String.valueOf(windowHeight));
        MCOptionUtils.save();
        getMcScale();

        new Thread(() -> {
            try {
                // Wait until the listener is attached
                synchronized(mSurfaceReadyListenerLock) {
                    if(mSurfaceReadyListener == null) mSurfaceReadyListenerLock.wait();
                }

                mSurfaceReadyListener.isReady();
            } catch (Throwable e) {
                Tools.showError(getContext(), e, true);
            }
        }, "JVM Main thread").start();
    }

    @Override
    public void onGrabState(boolean isGrabbing) {
        if(mLastGrabState != isGrabbing) {
            Log.i("MGLSurface", "Grabbing state changed! " + mLastGrabState + " -> " + isGrabbing);
            mCurrentTouchProcessor.prepareForSwitching();
            mCurrentTouchProcessor = pickEventProcessor(isGrabbing);
            mLastGrabState = isGrabbing;
        }
    }

    private TouchEventProcessor pickEventProcessor(boolean isGrabbing) {
        return isGrabbing ? mIngameProcessor : mInGUIProcessor;
    }

    private void updateGrabState(boolean isGrabbing) {

    }

    @Override
    public void onSurfaceAvailable(Surface surface) {
        appliedWidth = appliedHeight = 0;
        if (LauncherPreferences.PREF_PACING_FPS > 0 && pacingDisplayManager == null) {
            pacingDisplayManager = getContext().getSystemService(DisplayManager.class);
            if (pacingDisplayManager != null) pacingDisplayManager.registerDisplayListener(displayListener, null);
        }
        Platform.updateSurface(surface);
        if (mRefreshOnly) {
            refreshSize();
            return;
        }
        realStart();
        mRefreshOnly = true;
    }

    @Override
    public void onSurfaceResized() {
        if(PLATFORM != null)
            PLATFORM.surfaceUpdated();
    }

    @Override
    public void onSurfaceDestroyed(Surface surface) {
        if (pacingDisplayManager != null) {
            pacingDisplayManager.unregisterDisplayListener(displayListener);
            pacingDisplayManager = null;
        }
        removeCallbacks(deferredRefresh);
        refreshPending = false;
        Platform.destroySurface(surface);
    }

    /** A small interface called when the listener is ready for the first time */
    public interface SurfaceReadyListener {
        void isReady();
    }

    public void setSurfaceReadyListener(SurfaceReadyListener listener){
        synchronized (mSurfaceReadyListenerLock) {
            mSurfaceReadyListener = listener;
            mSurfaceReadyListenerLock.notifyAll();
        }
    }
    public static int getWindowWidth(){
        return windowWidth;
    }
    public static int getWindowHeight(){
        return windowHeight;
    }
    public static float getWindowRate(){
        return windowRate;
    }
    public double getCursorRatioX(){
        return cursorRatioX;
    }

    public double getCursorRatioY() {
        return cursorRatioY;
    }
    public SurfaceProvider getSurfaceProvider() {
        return mSurfaceProvider;
    }
}
