package git.artdeell.mojo.game;

import android.Manifest;
import android.app.Activity;
import android.content.Intent;
import android.content.SharedPreferences;
import android.media.projection.MediaProjectionConfig;
import android.media.projection.MediaProjectionManager;
import android.os.Build;
import android.util.DisplayMetrics;
import android.view.View;
import android.view.ViewGroup;
import android.widget.*;

import androidx.activity.result.ActivityResultLauncher;
import androidx.activity.result.contract.ActivityResultContracts;
import androidx.core.content.ContextCompat;
import com.kdt.SideDialogView;
import git.artdeell.mojo.R;
import git.artdeell.mojo.prefs.LauncherPreferences;

/** One recording per game activity. Permission and state transitions run on the UI thread. */
final class GameRecorder {
    static final int MIC = 1, INTERNAL = 2;
    private static final int[] HEIGHTS = {360, 480, 720, 1080, 0};
    private static final int[] FRAME_RATES = {25, 30, 45, 60, 90, 120};

    private static int frameRateIndex(int fps) {
        for (int i = 0; i < FRAME_RATES.length; i++) {
            if (FRAME_RATES[i] == fps) return i;
        }
        return 1; // Default to 30 FPS for missing or invalid preferences.
    }
    private final GameActivity activity;
    private final ActivityResultLauncher<String> audioPermission;
    private final ActivityResultLauncher<String> storagePermission;
    private final ActivityResultLauncher<Intent> capturePermission;
    private RecordingSession session;
    private boolean pending;
    private View source;
    private SideDialogView dialog;

    GameRecorder(GameActivity activity) {
        this.activity = activity;
        audioPermission = activity.registerForActivityResult(new ActivityResultContracts.RequestPermission(), granted -> {
            if (!pending) return;
            if (granted) requestScreen(); else denied();
        });
        capturePermission = activity.registerForActivityResult(new ActivityResultContracts.StartActivityForResult(), result -> {
            if (!pending) return;
            if (result.getResultCode() == Activity.RESULT_OK && result.getData() != null) begin(result.getData());
            else denied();
        });
        storagePermission = activity.registerForActivityResult(new ActivityResultContracts.RequestPermission(), granted -> {
            if (!pending) return;
            if (granted) requestAudio(); else denied();
        });
    }

    private void denied() {
        pending = false;
        Toast.makeText(activity, R.string.record_denied, Toast.LENGTH_SHORT).show();
    }

    void show(ViewGroup parent, View game) {
        if (dialog != null && dialog.isDisplaying()) return;
        if (pending || (session != null && session.stopping)) {
            Toast.makeText(activity, R.string.record_busy, Toast.LENGTH_SHORT).show();
            return;
        }
        source = game;
        dialog = new SideDialogView(activity, parent, R.layout.dialog_record_settings) {
            private Spinner spinner(int id, int position, String... labels) {
                Spinner view = mDialogContent.findViewById(id);
                ArrayAdapter<String> adapter = new ArrayAdapter<>(activity, android.R.layout.simple_spinner_item, labels);
                adapter.setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item);
                view.setAdapter(adapter);
                view.setSelection(Math.max(0, Math.min(position, labels.length - 1)));
                view.setEnabled(session == null);
                return view;
            }

            @Override protected void onInflate() {
                SharedPreferences prefs = LauncherPreferences.DEFAULT_PREF;
                String off = activity.getString(R.string.record_off), mic = activity.getString(R.string.record_mic);
                Spinner sound = spinner(R.id.record_sound, prefs.getInt("record_audio", 0), Build.VERSION.SDK_INT >= 29
                        ? new String[]{off, mic, activity.getString(R.string.record_internal)} : new String[]{off, mic});
                Spinner resolution = spinner(R.id.record_resolution, prefs.getInt("record_size", 1),
                        "360p", "480p", "720p", "1080p", activity.getString(R.string.record_native));
                String[] frameRateLabels = new String[FRAME_RATES.length];
                for (int i = 0; i < FRAME_RATES.length; i++) frameRateLabels[i] = FRAME_RATES[i] + " FPS";
                Spinner frameRate = spinner(R.id.record_fps, frameRateIndex(prefs.getInt("record_fps", 30)), frameRateLabels);
                Spinner screen = spinner(R.id.record_screen, prefs.getInt("record_scope", 0),
                        activity.getString(R.string.record_full), activity.getString(R.string.record_game));
                TextView rate = mDialogContent.findViewById(R.id.record_rate);
                SeekBar slider = mDialogContent.findViewById(R.id.record_slider);
                slider.setEnabled(session == null);
                slider.setProgress(prefs.getInt("record_mbps", 4) - 1);
                rate.setText(activity.getString(R.string.record_rate, slider.getProgress() + 1));
                slider.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
                    public void onProgressChanged(SeekBar bar, int value, boolean user) {
                        rate.setText(activity.getString(R.string.record_rate, value + 1));
                    }
                    public void onStartTrackingTouch(SeekBar bar) {}
                    public void onStopTrackingTouch(SeekBar bar) {}
                });
                setTitle(session == null ? R.string.record_title : R.string.record_active);
                setStartButtonListener(android.R.string.cancel, v -> disappear(true));
                setEndButtonListener(session == null ? R.string.record_start : R.string.record_stop, v -> {
                    v.setEnabled(false);
                    disappear(true);
                    if (session != null) { stop(); return; }
                    int audio = sound.getSelectedItemPosition();
                    prefs.edit().putInt("record_audio", audio).putInt("record_size", resolution.getSelectedItemPosition())
                            .putInt("record_fps", FRAME_RATES[frameRate.getSelectedItemPosition()])
                            .putInt("record_scope", screen.getSelectedItemPosition()).putInt("record_mbps", slider.getProgress() + 1).apply();
                    pending = true;
                    if (Build.VERSION.SDK_INT >= 23 && Build.VERSION.SDK_INT < 29)
                        storagePermission.launch(Manifest.permission.WRITE_EXTERNAL_STORAGE);
                    else requestAudio();
                });
            }
        };
        dialog.appear(true);
    }

    private void requestAudio() {
        if (LauncherPreferences.DEFAULT_PREF.getInt("record_audio", 0) == 0) requestScreen();
        else audioPermission.launch(Manifest.permission.RECORD_AUDIO);
    }

    private void requestScreen() {
        SharedPreferences prefs = LauncherPreferences.DEFAULT_PREF;
        if (prefs.getInt("record_scope", 0) == 1 && prefs.getInt("record_audio", 0) != INTERNAL) {
            begin(null);
            return;
        }
        try {
            MediaProjectionManager manager = (MediaProjectionManager) activity.getSystemService(Activity.MEDIA_PROJECTION_SERVICE);
            capturePermission.launch(Build.VERSION.SDK_INT >= 34
                    ? manager.createScreenCaptureIntent(MediaProjectionConfig.createConfigForDefaultDisplay())
                    : manager.createScreenCaptureIntent());
        } catch (RuntimeException e) { denied(); }
    }

    private void begin(Intent consent) {
        pending = false;
        SharedPreferences prefs = LauncherPreferences.DEFAULT_PREF;
        DisplayMetrics metrics = new DisplayMetrics();
        activity.getWindowManager().getDefaultDisplay().getRealMetrics(metrics);
        boolean gameOnly = prefs.getInt("record_scope", 0) == 1;
        View game = gameOnly ? source : null;
        if (gameOnly && (game == null || !game.isLaidOut() || !game.isAttachedToWindow())) {
            Toast.makeText(activity, activity.getString(R.string.record_failed, "Game surface unavailable"), Toast.LENGTH_LONG).show();
            return;
        }
        if (game != null) {
            metrics.widthPixels = game.getWidth();
            metrics.heightPixels = game.getHeight();
        }
        session = new RecordingSession(activity, game, metrics, HEIGHTS[prefs.getInt("record_size", 1)],
                prefs.getInt("record_mbps", 4), FRAME_RATES[frameRateIndex(prefs.getInt("record_fps", 30))],
                prefs.getInt("record_audio", 0), this::finished);
        if (consent == null) session.start(null);
        else {
            RecordingService.waiting = session;
            try {
                ContextCompat.startForegroundService(activity, new Intent(activity, RecordingService.class).putExtra("consent", consent));
            } catch (RuntimeException e) {
                RecordingService.waiting = null;
                session.fail(e);
            }
        }
    }

    private void finished() {
        session = null;
        if (dialog != null && dialog.isDisplaying()) dialog.disappear(true);
    }

    void stop() { if (session != null) session.stopping = true; }
    void destroy() { pending = false; stop(); }
}
