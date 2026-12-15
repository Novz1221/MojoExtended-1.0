package git.artdeell.mojo.input.buttons;

import static git.artdeell.mojo.game.platform.Platform.PLATFORM;

import android.annotation.SuppressLint;
import android.view.KeyEvent;
import android.view.View;

import git.artdeell.mojo.Tools;
import git.artdeell.mojo.input.ControlData;
import git.artdeell.mojo.input.ControlJoystickData;
import git.artdeell.mojo.input.ControlLayout;
import git.artdeell.mojo.input.handleview.EditControlSideDialog;

import git.artdeell.mojo.CallbackBridge;

import io.github.controlwear.virtual.joystick.android.JoystickView;

@SuppressLint("ViewConstructor")
public class ControlJoystick extends JoystickView implements ControlInterface {
    private static final int W = 1, D = 2, S = 4, A = 8;
    private static final int[] KEYS = {KeyEvent.KEYCODE_W, KeyEvent.KEYCODE_D,
            KeyEvent.KEYCODE_S, KeyEvent.KEYCODE_A};
    // Eight sectors, counterclockwise from east. Strength already includes the deadzone.
    private static final int[] SECTORS = {D, W | D, W, W | A, A, S | A, S, S | D};
    private ControlJoystickData mControlData;
    private int mHeldKeys;
    public ControlJoystick(ControlLayout parent, ControlJoystickData data) {
        super(parent.getContext());
        init(data, parent);
    }

    private static void sendInput(int mask, boolean isDown) {
        while (mask != 0) {
            int key = KEYS[Integer.numberOfTrailingZeros(mask)];
            PLATFORM.sendKeyEvent(key, isDown, CallbackBridge.getCurrentMods());
            mask &= mask - 1;
        }
    }

    private void init(ControlJoystickData data, ControlLayout layout) {
        mControlData = data;
        setProperties(preProcessProperties(data, layout));
        setDeadzone(35);
        setFixedCenter(data.absolute);
        setAutoReCenterButton(true);

        injectBehaviors();

        setOnMoveListener(new OnMoveListener() {
            @Override
            public void onMove(int angle, int strength) {
                int next = strength == 0 ? 0 : SECTORS[((angle + 22) / 45) & 7];
                if (next == mHeldKeys) return;
                sendInput(mHeldKeys & ~next, false);
                sendInput(next & ~mHeldKeys, true);
                mHeldKeys = next;
            }

            @Override
            public void onForwardLock(boolean isLocked) {
                PLATFORM.sendKeyEvent(KeyEvent.KEYCODE_CTRL_LEFT, isLocked, CallbackBridge.getCurrentMods());
            }
        });
    }

    @Override
    public View getControlView() {
        return this;
    }

    @Override
    public ControlData getProperties() {
        return mControlData;
    }

    @Override
    public void setProperties(ControlData properties, boolean changePos) {
        mControlData = (ControlJoystickData) properties;
        mControlData.isHideable = true;
        ControlInterface.super.setProperties(properties, changePos);
        postDelayed(() -> {
            setForwardLockDistance(mControlData.forwardLock ? (int) Tools.dpToPx(60) : 0);
            setFixedCenter(mControlData.absolute);
        }, 10);
    }

    @Override
    public void removeButton() {
        getControlLayoutParent().getLayout().mJoystickDataList.remove(getProperties());
        getControlLayoutParent().removeView(this);
    }

    @Override
    public void cloneButton() {
        ControlJoystickData data = new ControlJoystickData(mControlData);
        getControlLayoutParent().addJoystickButton(data);
    }

    @Override
    public void handlePressed() {/*STUB since non swipeable*/}

    @Override
    public void handleReleased() {/*STUB since non swipeable*/}


    @Override
    public void setBackground() {
        setBorderWidth((int) Tools.dpToPx(getProperties().strokeWidth * (getControlLayoutParent().getLayoutScale()/100f)));
        setBorderColor(getProperties().strokeColor);
        setBackgroundColor(getProperties().bgColor);
    }

    @Override
    public void loadEditValues(EditControlSideDialog editControlPopup) {
        editControlPopup.loadJoystickValues(mControlData);
    }

}
