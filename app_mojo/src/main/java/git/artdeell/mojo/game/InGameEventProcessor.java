package git.artdeell.mojo.game;

import android.os.Handler;
import android.os.Looper;
import android.view.MotionEvent;

import git.artdeell.mojo.input.mouse.LeftClickGesture;
import git.artdeell.mojo.input.mouse.RightClickGesture;
import git.artdeell.mojo.prefs.LauncherPreferences;

public class InGameEventProcessor extends TouchEventProcessor {
    private final Handler mGestureHandler = new Handler(Looper.getMainLooper());
    private final double mSensitivity;
    private boolean mEventTransitioned = true;
    private boolean mGesturesStarted;
    private final LeftClickGesture mLeftClickGesture = new LeftClickGesture(mGestureHandler);
    private final RightClickGesture mRightClickGesture = new RightClickGesture(mGestureHandler);

    public InGameEventProcessor(GameView hostView, double sensitivity) {
        super(hostView);
        mSensitivity = sensitivity;
    }

    @Override
    public boolean processTouchEvent(MotionEvent motionEvent) {
        switch (motionEvent.getActionMasked()) {
            case MotionEvent.ACTION_DOWN:
                mTracker.startTracking(motionEvent);
                if(LauncherPreferences.PREF_DISABLE_GESTURES) break;
                mEventTransitioned = false;
                checkGestures();
                break;
            case MotionEvent.ACTION_MOVE:
                mTracker.trackEvent(motionEvent);
                float[] motionVector = mTracker.getMotionVector();
                float deltaX = (float) (motionVector[0] * mSensitivity);
                float deltaY = (float) (motionVector[1] * mSensitivity);
                if (!LauncherPreferences.PREF_DISABLE_GESTURES) {
                    if (!mGesturesStarted) checkGestures();
                    if (deltaX != 0 || deltaY != 0) {
                        mLeftClickGesture.setMotion(deltaX, deltaY);
                        if (!mEventTransitioned) mRightClickGesture.setMotion(deltaX, deltaY);
                    }
                }
                if (deltaX != 0 || deltaY != 0) applyMoveVector(deltaX, deltaY);
                break;
            case MotionEvent.ACTION_UP:
            case MotionEvent.ACTION_CANCEL:
                mTracker.cancelTracking();
                cancelGestures(motionEvent.getActionMasked() == MotionEvent.ACTION_CANCEL);
        }
        return true;
    }

    @Override
    public void prepareForSwitching() {
        super.prepareForSwitching();
        cancelGestures(true);
    }

    private void checkGestures() {
        mGesturesStarted = true;
        mLeftClickGesture.inputEvent();
        // Only register right click events if it's a fresh event stream, not one after a transition.
        // This is done to avoid problems when people hold the button for just a bit too long after
        // exiting a menu for example.
        if(!mEventTransitioned) mRightClickGesture.inputEvent();
    }

    private void cancelGestures(boolean isSwitching) {
        mGesturesStarted = false;
        mEventTransitioned = true;
        mLeftClickGesture.cancel(isSwitching);
        mRightClickGesture.cancel(isSwitching);
    }
}
