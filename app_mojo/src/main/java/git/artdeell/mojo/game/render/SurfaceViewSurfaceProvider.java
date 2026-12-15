package git.artdeell.mojo.game.render;

import static git.artdeell.mojo.CallbackBridge.windowHeight;
import static git.artdeell.mojo.CallbackBridge.windowWidth;

import android.content.Context;
import android.view.SurfaceHolder;
import android.view.SurfaceView;
import android.view.View;

import androidx.annotation.NonNull;

public class SurfaceViewSurfaceProvider implements SurfaceProvider {
    private SurfaceView mSurfaceView;
    private int fixedWidth, fixedHeight;
    @Override
    public View create(Context context, SurfaceCallback callback) {
        mSurfaceView = new SurfaceView(context);
        mSurfaceView.getHolder().addCallback(new CallbackAdapter(callback));
        fixedWidth = fixedHeight = 0;
        updateSize(windowWidth, windowHeight);
        return mSurfaceView;
    }

    @Override
    public void updateSize(int width, int height) {
        // The holder retains its fixed size across surface recreation.
        if (width <= 0 || height <= 0 || (width == fixedWidth && height == fixedHeight)) return;
        mSurfaceView.getHolder().setFixedSize(width, height);
        fixedWidth = width;
        fixedHeight = height;
    }

    private static class CallbackAdapter implements SurfaceHolder.Callback {
        private final SurfaceCallback mCallback;

        private CallbackAdapter(SurfaceCallback mCallback) {
            this.mCallback = mCallback;
        }

        @Override
        public void surfaceChanged(@NonNull SurfaceHolder surfaceHolder, int fmt, int width, int height) {
            mCallback.onSurfaceResized();
        }

        @Override
        public void surfaceCreated(@NonNull SurfaceHolder surfaceHolder) {
            mCallback.onSurfaceAvailable(surfaceHolder.getSurface());
        }

        @Override
        public void surfaceDestroyed(@NonNull SurfaceHolder surfaceHolder) {
            mCallback.onSurfaceDestroyed(surfaceHolder.getSurface());
        }
    }
}
