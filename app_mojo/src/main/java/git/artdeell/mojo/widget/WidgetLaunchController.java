package git.artdeell.mojo.widget;

import android.app.Activity;
import android.app.ActivityManager;
import android.appwidget.AppWidgetManager;
import android.content.Intent;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.widget.Toast;

import androidx.appcompat.app.AlertDialog;

import java.util.ArrayList;
import java.util.List;

import git.artdeell.mojo.LauncherActivity;
import git.artdeell.mojo.MojoApplication;
import git.artdeell.mojo.R;
import git.artdeell.mojo.Tools;
import git.artdeell.mojo.extra.ExtraConstants;
import git.artdeell.mojo.extra.ExtraCore;
import git.artdeell.mojo.instances.Instance;
import git.artdeell.mojo.instances.Instances;
import git.artdeell.mojo.progresskeeper.ProgressKeeper;
import git.artdeell.mojo.services.GameService;
import com.kdt.mcgui.ProgressLayout;

/** Runs widget requests only after the normal storage, preferences and launcher setup. */
public final class WidgetLaunchController {
    private final LauncherActivity activity;
    private final Handler handler = new Handler(Looper.getMainLooper());
    private final int widgetId;
    private final boolean configure;
    private boolean done, resumed, processing, versionsReady;
    private boolean checkingInstance;
    private Instance pending;
    private AlertDialog chooser;
    private final Runnable launchWhenReady = this::launchWhenReady;

    public WidgetLaunchController(LauncherActivity activity, Bundle state) {
        this.activity = activity;
        Intent intent = activity.getIntent();
        String action = intent.getAction();
        configure = AppWidgetManager.ACTION_APPWIDGET_CONFIGURE.equals(action);
        widgetId = intent.getIntExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, AppWidgetManager.INVALID_APPWIDGET_ID);
        done = (!configure && !MinecraftWidget.ACTION_PLAY.equals(action))
                || !MinecraftWidget.isValid(activity, widgetId)
                || (state != null && state.getBoolean("widget_request_done", false));
        if (configure) activity.setResult(Activity.RESULT_CANCELED);
    }

    public void versionsReady() {
        versionsReady = true;
        if (resumed && pending != null) launchWhenReady();
    }

    public void resume() {
        resumed = true;
        if (!done && !configure && ProgressKeeper.hasProgressKey(ProgressLayout.DOWNLOAD_GAME)) {
            cancelPendingLaunch();
            Toast.makeText(activity, R.string.tasks_ongoing, Toast.LENGTH_LONG).show();
            return;
        }
        if (pending != null) launchWhenReady();
        else if (!done && !processing) loadInstances();
    }

    /** A manual Play takes priority over an unstarted widget request. */
    public void cancelPendingLaunch() {
        done = true;
        pending = null;
        handler.removeCallbacks(launchWhenReady);
        if (chooser != null) chooser.dismiss();
    }

    public void pause() {
        resumed = false;
        handler.removeCallbacks(launchWhenReady);
    }

    public void saveState(Bundle state) {
        state.putBoolean("widget_request_done", done);
    }

    public void destroy() {
        pause();
        if (chooser != null) chooser.dismiss();
    }

    private void loadInstances() {
        processing = true;
        MojoApplication.sExecutorService.execute(() -> {
            try {
                List<Instance> instances = new ArrayList<>();
                for (Instance instance : Instances.loadAllInstances()) {
                    if (Tools.isValidString(instance.versionId) && instance.installer == null) instances.add(instance);
                }
                instances.sort((a, b) -> label(a).compareToIgnoreCase(label(b)));
                activity.runOnUiThread(() -> {
                    if (activity.isDestroyed() || activity.isFinishing()) return;
                    processing = false;
                    if (!resumed) return;
                    String root = MinecraftWidget.instance(activity, widgetId);
                    if (!configure && root != null) {
                        for (Instance instance : instances) {
                            if (root.equals(instance.getRootDirectory().getName())) {
                                prepareLaunch(instance);
                                return;
                            }
                        }
                        Toast.makeText(activity, R.string.widget_missing, Toast.LENGTH_LONG).show();
                    }
                    choose(instances);
                });
            } catch (Exception e) {
                activity.runOnUiThread(() -> {
                    processing = false;
                    if (!activity.isDestroyed() && !activity.isFinishing()) {
                        done = true;
                        Tools.showError(activity, e);
                    }
                });
            }
        });
    }

    private static String label(Instance instance) {
        return Tools.isValidString(instance.name) ? instance.name + " · " + instance.versionId : instance.versionId;
    }

    private void choose(List<Instance> instances) {
        if (instances.isEmpty()) {
            done = true;
            chooser = new AlertDialog.Builder(activity).setTitle(R.string.widget_choose).setMessage(R.string.widget_empty)
                    .setPositiveButton(android.R.string.ok, (d, w) -> { if (configure) activity.finish(); }).show();
            return;
        }
        processing = true;
        CharSequence[] labels = new CharSequence[instances.size()];
        for (int i = 0; i < labels.length; i++) labels[i] = label(instances.get(i));
        chooser = new AlertDialog.Builder(activity).setTitle(R.string.widget_choose)
                .setItems(labels, (dialog, position) -> {
                    Instance instance = instances.get(position);
                    if (!MinecraftWidget.isValid(activity, widgetId)) {
                        done = true;
                        activity.finish();
                        return;
                    }
                    if (!MinecraftWidget.save(activity, widgetId, instance.getRootDirectory().getName(), label(instance))) {
                        done = true;
                        Toast.makeText(activity, R.string.widget_save_failed, Toast.LENGTH_LONG).show();
                        return;
                    }
                    if (configure) {
                        done = true;
                        activity.setResult(Activity.RESULT_OK, new Intent().putExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, widgetId));
                        activity.finish();
                    } else prepareLaunch(instance);
                })
                .setNegativeButton(android.R.string.cancel, (dialog, which) -> cancel())
                .setOnCancelListener(dialog -> cancel()).create();
        chooser.show();
    }

    private void cancel() {
        done = true;
        if (configure) activity.finish();
    }

    private void prepareLaunch(Instance instance) {
        pending = instance;
        processing = true;
        Toast.makeText(activity, R.string.widget_loading, Toast.LENGTH_SHORT).show();
        launchWhenReady();
    }

    private void launchWhenReady() {
        handler.removeCallbacks(launchWhenReady);
        if (!resumed || done || pending == null || activity.isFinishing() || activity.isDestroyed()) return;
        if (ProgressKeeper.hasProgressKey(ProgressLayout.DOWNLOAD_GAME)) {
            cancelPendingLaunch();
            Toast.makeText(activity, R.string.tasks_ongoing, Toast.LENGTH_LONG).show();
            return;
        }
        if (!versionsReady || ProgressKeeper.hasOngoingTasks()) {
            handler.postDelayed(launchWhenReady, 250);
            return;
        }
        if (checkingInstance) return;
        checkingInstance = true;
        String root = pending.getRootDirectory().getName();
        // The profile may have been edited, removed or renamed while preparation was running.
        MojoApplication.sExecutorService.execute(() -> {
            try {
                Instance fresh = null;
                for (Instance instance : Instances.loadAllInstances()) {
                    if (root.equals(instance.getRootDirectory().getName())
                            && Tools.isValidString(instance.versionId) && instance.installer == null) {
                        fresh = instance;
                        break;
                    }
                }
                Instance selected = fresh;
                activity.runOnUiThread(() -> {
                    checkingInstance = false;
                    if (done || activity.isFinishing() || activity.isDestroyed()) return;
                    if (selected == null) {
                        pending = null;
                        processing = false;
                        if (resumed) loadInstances();
                    } else {
                        pending = selected;
                        if (!resumed) return;
                        if (ProgressKeeper.hasProgressKey(ProgressLayout.DOWNLOAD_GAME)) {
                            cancelPendingLaunch();
                            Toast.makeText(activity, R.string.tasks_ongoing, Toast.LENGTH_LONG).show();
                            return;
                        }
                        if (ProgressKeeper.hasOngoingTasks()) {
                            handler.postDelayed(launchWhenReady, 250);
                            return;
                        }
                        startSelected(selected);
                    }
                });
            } catch (Exception e) {
                activity.runOnUiThread(() -> {
                    checkingInstance = false;
                    if (!done && !activity.isFinishing() && !activity.isDestroyed()) {
                        cancelPendingLaunch();
                        Tools.showError(activity, e);
                    }
                });
            }
        });
    }

    @SuppressWarnings("deprecation") // Android still exposes this app's own services.
    private boolean gameIsRunning() {
        ActivityManager manager = (ActivityManager) activity.getSystemService(Activity.ACTIVITY_SERVICE);
        if (manager == null) return false;
        List<ActivityManager.RunningServiceInfo> services = manager.getRunningServices(Integer.MAX_VALUE);
        if (services == null) return false;
        for (ActivityManager.RunningServiceInfo service : services) {
            if (GameService.class.getName().equals(service.service.getClassName())
                    && activity.getPackageName().equals(service.service.getPackageName())) return true;
        }
        return false;
    }

    private void startSelected(Instance selected) {
        done = true; // A failed login/download must not cause another launch on activity resume.
        pending = null;
        if (!MinecraftWidget.isValid(activity, widgetId)) return;
        if (gameIsRunning()) {
            Toast.makeText(activity, R.string.widget_game_running, Toast.LENGTH_LONG).show();
            return;
        }
        MinecraftWidget.save(activity, widgetId, selected.getRootDirectory().getName(), label(selected));
        Instances.setSelectedInstance(selected);
        ExtraCore.setValue(ExtraConstants.REFRESH_VERSION_SPINNER, null);
        activity.launchSelected(null);
    }
}
