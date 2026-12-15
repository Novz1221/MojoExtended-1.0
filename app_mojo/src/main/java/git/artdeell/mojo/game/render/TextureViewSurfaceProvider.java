package git.artdeell.mojo.game.render;

import static git.artdeell.mojo.CallbackBridge.windowHeight;
import static git.artdeell.mojo.CallbackBridge.windowWidth;

import android.content.Context;
import android.graphics.SurfaceTexture;
import android.view.Surface;
import android.view.TextureView;
import android.view.View;

import androidx.annotation.NonNull;

public class TextureViewSurfaceProvider implements SurfaceProvider {
    private SurfaceTexture texture;
    private Surface surface;
    private int bufferWidth, bufferHeight;
    private SurfaceCallback mCallback;

    @Override
    public View create(Context context, SurfaceCallback callback) {
        mCallback = callback;
        TextureView mTextureView = new TextureView(context);
        mTextureView.setOpaque(true);
        mTextureView.setAlpha(1.0f);
        mTextureView.setSurfaceTextureListener(new CallbackAdapter());
        return mTextureView;
    }

    @Override
    public void updateSize(int width, int height) {
        if (setBufferSize(width, height)) mCallback.onSurfaceResized();
    }

    private boolean setBufferSize(int width, int height) {
        if (texture == null || width <= 0 || height <= 0) return false;
        if (width == bufferWidth && height == bufferHeight) return false;
        texture.setDefaultBufferSize(width, height);
        bufferWidth = width;
        bufferHeight = height;
        return true;
    }

    private class CallbackAdapter implements TextureView.SurfaceTextureListener {

        @Override
        public void onSurfaceTextureAvailable(@NonNull SurfaceTexture surfaceTexture, int width, int height) {
            texture = surfaceTexture;
            bufferWidth = width;
            bufferHeight = height;
            setBufferSize(windowWidth, windowHeight);
            surface = new Surface(surfaceTexture);
            mCallback.onSurfaceAvailable(surface);
        }

        @Override
        public boolean onSurfaceTextureDestroyed(@NonNull SurfaceTexture surfaceTexture) {
            if (surfaceTexture != texture) return true;
            Surface old = surface;
            texture = null;
            surface = null;
            try {
                mCallback.onSurfaceDestroyed(old);
            } finally {
                // Only the wrapper belongs to us. TextureView releases the texture.
                old.release();
            }
            return true;
        }

        @Override
        public void onSurfaceTextureSizeChanged(@NonNull SurfaceTexture surfaceTexture, int width, int height) {
            if (surfaceTexture != texture) return;
            // TextureView resets the default buffer to the view size before this callback.
            bufferWidth = width;
            bufferHeight = height;
            setBufferSize(windowWidth, windowHeight);
            mCallback.onSurfaceResized();
        }

        @Override
        public void onSurfaceTextureUpdated(@NonNull SurfaceTexture surfaceTexture) {

        }
    }
}
