package git.artdeell.mojo.game;

import android.content.Context;
import android.content.ContentValues;
import android.net.Uri;
import android.os.Build;
import android.os.Environment;
import android.os.ParcelFileDescriptor;
import android.provider.MediaStore;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.hardware.display.DisplayManager;
import android.hardware.display.VirtualDisplay;
import android.media.*;
import android.media.projection.MediaProjection;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.util.DisplayMetrics;
import android.util.Log;
import android.view.*;
import android.widget.Toast;

import java.io.File;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.Locale;

import git.artdeell.mojo.R;

/** All codec, audio and muxer calls are serialized on one worker. */
final class RecordingSession {
    private static final int RATE = 44100;
    private final Handler main = new Handler(Looper.getMainLooper());
    private final Context context;
    private final View game;
    private final int width, height, dpi, mbps, fps;
    private final Runnable finished;
    final int audio;
    volatile boolean stopping;
    RecordingService service;
    private MediaProjection projection;
    private VirtualDisplay display;
    private Surface input;
    private AudioRecord recorder;
    private MediaMuxer muxer;
    private Track video, sound;
    private boolean writing, audioEnded;
    private long samples;
    private Bitmap frame;
    private volatile boolean copying, ready;
    private volatile Exception copyError;

    RecordingSession(Context context, View game, DisplayMetrics metrics, int target, int mbps, int fps, int audio, Runnable finished) {
        this.context = context.getApplicationContext();
        this.game = game;
        this.audio = audio;
        this.mbps = mbps;
        this.fps = fps;
        this.finished = finished;
        dpi = metrics.densityDpi;
        double scale = target == 0 ? 1 : Math.min(1, (double) target / Math.max(1, metrics.heightPixels));
        width = (int) Math.round(metrics.widthPixels * scale) & ~1;
        height = (int) Math.round(metrics.heightPixels * scale) & ~1;
    }

    void start(MediaProjection token) {
        projection = token;
        if (token != null) token.registerCallback(new MediaProjection.Callback() {
            @Override public void onStop() { stopping = true; }
        }, main);
        new Thread(this::run, "MojoRecord").start();
    }

    private void run() {
        File file = null;
        Uri item = null;
        String name = "Mojo_" + new SimpleDateFormat("yyyyMMdd_HHmmss_SSS", Locale.US).format(new Date()) + ".mp4";
        Throwable error = null;
        try {
            if (Build.VERSION.SDK_INT >= 29) {
                ContentValues values = new ContentValues();
                values.put(MediaStore.Video.Media.DISPLAY_NAME, name);
                values.put(MediaStore.Video.Media.MIME_TYPE, "video/mp4");
                values.put(MediaStore.Video.Media.RELATIVE_PATH, Environment.DIRECTORY_MOVIES + "/");
                values.put(MediaStore.Video.Media.IS_PENDING, 1);
                item = context.getContentResolver().insert(MediaStore.Video.Media.EXTERNAL_CONTENT_URI, values);
                if (item == null) throw new IOException("Cannot create video in Movies");
                try (ParcelFileDescriptor fd = context.getContentResolver().openFileDescriptor(item, "rw")) {
                    if (fd == null) throw new IOException("Cannot open video in Movies");
                    muxer = new MediaMuxer(fd.getFileDescriptor(), MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4);
                }
            } else {
                File folder = Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_MOVIES);
                if (!folder.isDirectory() && !folder.mkdirs()) throw new IOException(folder.toString());
                File target = new File(folder, name);
                if (!target.createNewFile()) throw new IOException("Video already exists");
                file = target;
                muxer = new MediaMuxer(file.getAbsolutePath(), MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4);
            }
            MediaFormat format = MediaFormat.createVideoFormat(MediaFormat.MIMETYPE_VIDEO_AVC, width, height);
            format.setInteger(MediaFormat.KEY_COLOR_FORMAT, MediaCodecInfo.CodecCapabilities.COLOR_FormatSurface);
            format.setInteger(MediaFormat.KEY_BIT_RATE, mbps * 1_000_000);
            format.setInteger(MediaFormat.KEY_FRAME_RATE, fps);
            if (Build.VERSION.SDK_INT >= 29) format.setFloat(MediaFormat.KEY_MAX_FPS_TO_ENCODER, (float) fps);
            format.setInteger(MediaFormat.KEY_I_FRAME_INTERVAL, 2);
            video = new Track(format);
            input = video.codec.createInputSurface();
            video.codec.start();
            if (game == null) {
                display = projection.createVirtualDisplay("MojoRecord", width, height, dpi,
                        DisplayManager.VIRTUAL_DISPLAY_FLAG_AUTO_MIRROR, input, null, main);
                if (display == null) throw new IOException("Virtual display unavailable");
            } else frame = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888);
            if (audio != 0) openAudio();
            encode();
            if (!writing || !video.written || (sound != null && !sound.written)) throw new IOException("No frames");
            muxer.stop();
        } catch (Exception | OutOfMemoryError e) {
            error = e;
        } finally {
            stopping = true;
            if (display != null) release(display::release);
            if (projection != null) release(projection::stop);
            if (recorder != null) release(recorder::release);
            if (input != null) release(input::release);
            if (video != null) release(video.codec::release);
            if (sound != null) release(sound.codec::release);
            if (muxer != null) release(muxer::release);
        }
        if (error == null && item != null) {
            try {
                ContentValues values = new ContentValues();
                values.put(MediaStore.Video.Media.IS_PENDING, 0);
                if (context.getContentResolver().update(item, values, null, null) != 1)
                    throw new IOException("Cannot publish video in Movies");
            } catch (Exception e) { error = e; }
        }
        if (error != null) {
            if (file != null) file.delete();
            if (item != null) {
                Uri incomplete = item;
                release(() -> context.getContentResolver().delete(incomplete, null, null));
            }
            fail(error);
        } else {
            if (file != null) MediaScannerConnection.scanFile(context, new String[]{file.getAbsolutePath()},
                    new String[]{"video/mp4"}, null);
            complete(context.getString(R.string.record_saved, Environment.DIRECTORY_MOVIES + "/" + name));
        }
    }

    private static void release(Runnable action) {
        try { action.run(); } catch (RuntimeException e) { Log.w("MojoRecord", "Release", e); }
    }

    void fail(Throwable e) {
        Log.e("MojoRecord", "Recording failed", e);
        complete(context.getString(R.string.record_failed, e.toString()));
    }

    private void complete(String message) {
        main.post(() -> {
            if (service != null) service.stopSelf();
            finished.run();
            Toast.makeText(context, message, Toast.LENGTH_LONG).show();
        });
    }

    private void openAudio() throws IOException {
        int channels = audio == GameRecorder.MIC ? 1 : 2;
        AudioFormat pcm = new AudioFormat.Builder().setSampleRate(RATE).setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                .setChannelMask(channels == 1 ? AudioFormat.CHANNEL_IN_MONO : AudioFormat.CHANNEL_IN_STEREO).build();
        AudioRecord.Builder builder = new AudioRecord.Builder().setAudioFormat(pcm).setBufferSizeInBytes(65536);
        if (audio == GameRecorder.MIC) builder.setAudioSource(MediaRecorder.AudioSource.MIC);
        else if (android.os.Build.VERSION.SDK_INT >= 29) {
            builder.setAudioPlaybackCaptureConfig(new AudioPlaybackCaptureConfiguration.Builder(projection)
                    .addMatchingUid(android.os.Process.myUid()).addMatchingUsage(AudioAttributes.USAGE_GAME)
                    .addMatchingUsage(AudioAttributes.USAGE_MEDIA).addMatchingUsage(AudioAttributes.USAGE_UNKNOWN).build());
        } else throw new IOException("Android 10+ required");
        recorder = builder.build();
        MediaFormat format = MediaFormat.createAudioFormat(MediaFormat.MIMETYPE_AUDIO_AAC, RATE, channels);
        format.setInteger(MediaFormat.KEY_AAC_PROFILE, MediaCodecInfo.CodecProfileLevel.AACObjectLC);
        format.setInteger(MediaFormat.KEY_BIT_RATE, 128000);
        sound = new Track(format);
        sound.codec.start();
        recorder.startRecording();
        if (recorder.getRecordingState() != AudioRecord.RECORDSTATE_RECORDING) throw new IOException("Audio unavailable");
    }

    private int audioInput = -1;
    private void feedAudio(boolean end) throws IOException {
        if (audioEnded) return;
        if (audioInput < 0) audioInput = sound.codec.dequeueInputBuffer(0);
        if (audioInput < 0) return;
        ByteBuffer buffer = sound.codec.getInputBuffer(audioInput);
        int bytes = end ? 0 : recorder.read(buffer, buffer.capacity(), AudioRecord.READ_NON_BLOCKING);
        if (bytes < 0) throw new IOException("Audio read: " + bytes);
        if (!end && bytes == 0) return;
        sound.codec.queueInputBuffer(audioInput, 0, bytes, samples * 1_000_000L / RATE,
                end ? MediaCodec.BUFFER_FLAG_END_OF_STREAM : 0);
        samples += bytes / (audio == GameRecorder.MIC ? 2 : 4);
        audioInput = -1;
        audioEnded = end;
    }

    // Only the game surface is copied. The drawer, controls and other windows stay interactive.
    private void copyFrame() {
        if (stopping) return;
        try {
            if (game instanceof TextureView texture) {
                if (!texture.isAvailable() || texture.getBitmap(frame) == null) throw new IllegalStateException("Texture unavailable");
                ready = true;
            } else {
                PixelCopy.request((SurfaceView) game, frame, result -> {
                    if (result == PixelCopy.SUCCESS) ready = true;
                    else if (result == PixelCopy.ERROR_SOURCE_NO_DATA) copying = false;
                    else copyError = new IOException("PixelCopy: " + result);
                }, main);
            }
        } catch (RuntimeException e) { copyError = e; }
    }

    private void encode() throws IOException {
        long start = SystemClock.elapsedRealtime(), deadline = 0;
        long nextFrameNanos = SystemClock.elapsedRealtimeNanos();
        long frameIntervalNanos = 1_000_000_000L / fps;
        while (!video.ended || (sound != null && !sound.ended)) {
            long now = SystemClock.elapsedRealtime();
            if (copyError != null) throw new IOException(copyError);
            if (stopping && deadline == 0) {
                deadline = now + 4000;
                if (display != null) display.setSurface(null);
                video.codec.signalEndOfInputStream();
            }
            if ((deadline != 0 && now > deadline) || (!writing && now - start > 8000)) throw new IOException("Encoder timeout");
            if (game != null && deadline == 0) {
                if (ready) {
                    Canvas canvas = input.lockHardwareCanvas();
                    try { canvas.drawBitmap(frame, 0, 0, null); }
                    finally { input.unlockCanvasAndPost(canvas); }
                    ready = copying = false;
                }
                long nowNanos = SystemClock.elapsedRealtimeNanos();
                if (!copying && nowNanos >= nextFrameNanos) {
                    copying = true;
                    main.post(this::copyFrame);
                    nextFrameNanos += frameIntervalNanos;
                    // Skip missed deadlines rather than queueing a burst of stale frames.
                    if (nextFrameNanos <= nowNanos) nextFrameNanos = nowNanos + frameIntervalNanos;
                }
            }
            if (sound != null) feedAudio(deadline != 0);
            video.drain(5000);
            if (sound != null) sound.drain(0);
            if (video.ended || (!writing && video.index >= 0)) SystemClock.sleep(3);
            if (!writing && video.index >= 0 && (sound == null || sound.index >= 0)) {
                muxer.start();
                writing = true;
                main.post(() -> Toast.makeText(context, R.string.record_active, Toast.LENGTH_SHORT).show());
            }
        }
    }

    private final class Track {
        final MediaCodec codec;
        final MediaCodec.BufferInfo info = new MediaCodec.BufferInfo();
        int index = -1;
        long first = Long.MIN_VALUE;
        boolean ended, written;

        Track(MediaFormat format) throws IOException {
            codec = MediaCodec.createEncoderByType(format.getString(MediaFormat.KEY_MIME));
            try { codec.configure(format, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE); }
            catch (RuntimeException e) { codec.release(); throw e; }
        }

        void drain(long timeout) {
            // Keep the first keyframe queued until both output formats are known.
            if (ended || (index >= 0 && !writing)) return;
            int slot = codec.dequeueOutputBuffer(info, timeout);
            if (slot == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) index = muxer.addTrack(codec.getOutputFormat());
            if (slot < 0) return;
            try {
                if (info.size > 0 && (info.flags & MediaCodec.BUFFER_FLAG_CODEC_CONFIG) == 0) {
                    if (first == Long.MIN_VALUE) first = info.presentationTimeUs;
                    info.presentationTimeUs -= first;
                    muxer.writeSampleData(index, codec.getOutputBuffer(slot), info);
                    written = true;
                }
                ended = (info.flags & MediaCodec.BUFFER_FLAG_END_OF_STREAM) != 0;
            } finally { codec.releaseOutputBuffer(slot, false); }
        }
    }
}
