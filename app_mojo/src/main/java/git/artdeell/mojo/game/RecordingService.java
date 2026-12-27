package git.artdeell.mojo.game;

import android.app.*;
import android.content.Intent;
import android.content.pm.ServiceInfo;
import android.media.projection.MediaProjectionManager;
import android.os.Build;
import android.os.IBinder;
import git.artdeell.mojo.R;

/** Runs in :game. Android requires foreground promotion before redeeming projection consent. */
public final class RecordingService extends Service {
    static RecordingSession waiting;
    private RecordingSession active;

    @Override public IBinder onBind(Intent intent) { return null; }

    @Override public int onStartCommand(Intent intent, int flags, int id) {
        if ("stop".equals(intent.getAction())) {
            if (active != null) active.stopping = true;
            else stopSelf();
            return START_NOT_STICKY;
        }
        active = waiting;
        waiting = null;
        if (active == null) { stopSelf(); return START_NOT_STICKY; }
        try {
            String channel = "game_recording";
            Notification.Builder builder;
            if (Build.VERSION.SDK_INT >= 26) {
                getSystemService(NotificationManager.class).createNotificationChannel(new NotificationChannel(
                        channel, getString(R.string.record_menu), NotificationManager.IMPORTANCE_LOW));
                builder = new Notification.Builder(this, channel);
            } else builder = new Notification.Builder(this);
            PendingIntent stop = PendingIntent.getService(this, 0, new Intent(this, RecordingService.class).setAction("stop"), PendingIntent.FLAG_IMMUTABLE);
            Notification notification = builder.setSmallIcon(android.R.drawable.ic_menu_camera)
                    .setContentTitle(getString(R.string.record_active)).setOngoing(true).setUsesChronometer(true)
                    .addAction(android.R.drawable.ic_media_pause, getString(R.string.record_stop), stop).build();
            if (Build.VERSION.SDK_INT >= 29) {
                int type = ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION;
                if (Build.VERSION.SDK_INT >= 30 && active.audio == GameRecorder.MIC) type |= ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE;
                startForeground(9247, notification, type);
            } else startForeground(9247, notification);
            Intent consent = intent.getParcelableExtra("consent");
            active.service = this;
            MediaProjectionManager manager = (MediaProjectionManager) getSystemService(MEDIA_PROJECTION_SERVICE);
            active.start(manager.getMediaProjection(Activity.RESULT_OK, consent));
        } catch (RuntimeException e) {
            active.fail(e);
            stopSelf();
        }
        return START_NOT_STICKY;
    }

    @Override public void onDestroy() {
        if (active != null) active.stopping = true;
        super.onDestroy();
    }
}
