package git.artdeell.mojo.game;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;

import git.artdeell.mojo.utils.RustCore;

/** Per-session clock, accessed only by the recorder worker. No allocation per frame/packet. */
final class RecordingClock {
    // Native-endian i64 layout shared with mojocore/recording.rs. Never share with the game pacer.
    private static final int FPS = 0, EPOCH = 8, NEXT_SLOT = 16, RATE = 24, CHANNELS = 32, SAMPLES = 40;
    private static final long SECOND = 1_000_000_000L;
    private final ByteBuffer state = ByteBuffer.allocateDirect(48).order(ByteOrder.nativeOrder());
    private boolean nativeEnabled = RustCore.available;

    RecordingClock(int fps, int sampleRate, int channels) {
        if (fps < 1 || fps > 240 || sampleRate < 1 || sampleRate > 192000 || channels < 1 || channels > 2) {
            throw new IllegalArgumentException("Invalid recording clock parameters");
        }
        state.putLong(FPS, fps);
        state.putLong(RATE, sampleRate);
        state.putLong(CHANNELS, channels);
    }

    void startVideo(long nowNanos) {
        state.putLong(EPOCH, nowNanos);
        state.putLong(NEXT_SLOT, 0);
    }

    boolean captureDue(long nowNanos) {
        return step(0, nowNanos) == 1;
    }

    long audioTimestampUs(int bytes) {
        if (bytes < 0 || bytes % (state.getLong(CHANNELS) * 2) != 0) {
            throw new IllegalArgumentException("Incomplete PCM frame");
        }
        return step(1, bytes);
    }

    long pollTimeoutUs(long nowNanos) {
        return step(2, nowNanos);
    }

    private long step(int operation, long value) {
        if (nativeEnabled) {
            long result = RustCore.stepRecording(state, operation, value);
            if (result != Long.MIN_VALUE) return result;
            nativeEnabled = false;
        }
        // Same state and absolute deadlines if Rust was omitted or an older library was loaded.
        long fps = state.getLong(FPS);
        if (operation == 0) {
            long elapsed = value - state.getLong(EPOCH);
            if (elapsed < 0) return 0;
            long slot = (elapsed / SECOND) * fps + (elapsed % SECOND) * fps / SECOND;
            if (slot < state.getLong(NEXT_SLOT)) return 0;
            state.putLong(NEXT_SLOT, slot + 1);
            return 1;
        }
        if (operation == 1) {
            long samples = state.getLong(SAMPLES), rate = state.getLong(RATE);
            long timestamp = (samples / rate) * 1_000_000L + (samples % rate) * 1_000_000L / rate;
            state.putLong(SAMPLES, samples + value / (state.getLong(CHANNELS) * 2));
            return timestamp;
        }
        long slot = state.getLong(NEXT_SLOT);
        long deadline = state.getLong(EPOCH) + (slot / fps) * SECOND + ((slot % fps) * SECOND + fps - 1) / fps;
        return Math.max(500, Math.min(5000, Math.max(0, deadline - value) / 1000));
    }
}
