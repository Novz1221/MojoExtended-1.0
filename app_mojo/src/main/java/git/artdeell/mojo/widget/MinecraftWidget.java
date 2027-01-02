package git.artdeell.mojo.widget;

import android.app.PendingIntent;
import android.appwidget.AppWidgetManager;
import android.appwidget.AppWidgetProvider;
import android.appwidget.AppWidgetProviderInfo;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.net.Uri;
import android.os.Bundle;
import android.widget.RemoteViews;

import git.artdeell.mojo.R;
import git.artdeell.mojo.TestStorageActivity;

/** Each home-screen widget owns its own instance choice, separate from the launcher selection. */
public final class MinecraftWidget extends AppWidgetProvider {
    public static final String ACTION_PLAY = "git.artdeell.mojo.widget.PLAY";
    private static SharedPreferences preferences(Context context) {
        return context.getSharedPreferences("minecraft_widgets", Context.MODE_PRIVATE);
    }

    public static boolean isValid(Context context, int id) {
        AppWidgetProviderInfo info = AppWidgetManager.getInstance(context).getAppWidgetInfo(id);
        return info != null && new ComponentName(context, MinecraftWidget.class).equals(info.provider);
    }

    public static String instance(Context context, int id) {
        return preferences(context).getString("instance_" + id, null);
    }

    public static boolean save(Context context, int id, String root, String label) {
        if (!preferences(context).edit().putString("instance_" + id, root)
                .putString("label_" + id, label).commit()) return false;
        update(context, id);
        return true;
    }

    private static PendingIntent intent(Context context, int id, boolean configure) {
        Intent intent = new Intent(context, TestStorageActivity.class)
                .setAction(configure ? AppWidgetManager.ACTION_APPWIDGET_CONFIGURE : ACTION_PLAY)
                .setData(Uri.parse("mojo-widget://" + (configure ? "configure/" : "play/") + id))
                .putExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, id);
        return PendingIntent.getActivity(context, id, intent,
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
    }

    public static void update(Context context, int id) {
        RemoteViews views = new RemoteViews(context.getPackageName(), R.layout.widget_minecraft);
        String label = preferences(context).getString("label_" + id, context.getString(R.string.widget_choose));
        views.setTextViewText(R.id.widget_version, label);
        views.setContentDescription(R.id.widget_play, context.getString(R.string.widget_play_description, label));
        views.setOnClickPendingIntent(R.id.widget_play, intent(context, id, false));
        views.setOnClickPendingIntent(R.id.widget_version, intent(context, id, false));
        views.setOnClickPendingIntent(R.id.widget_configure, intent(context, id, true));
        AppWidgetManager.getInstance(context).updateAppWidget(id, views);
    }

    @Override
    public void onUpdate(Context context, AppWidgetManager manager, int[] ids) {
        for (int id : ids) update(context, id);
    }

    @Override
    public void onDeleted(Context context, int[] ids) {
        SharedPreferences.Editor editor = preferences(context).edit();
        for (int id : ids) editor.remove("instance_" + id).remove("label_" + id);
        editor.apply();
    }

    @Override
    public void onRestored(Context context, int[] oldIds, int[] newIds) {
        SharedPreferences saved = preferences(context);
        String[] roots = new String[oldIds.length], labels = new String[oldIds.length];
        for (int i = 0; i < oldIds.length; i++) {
            roots[i] = saved.getString("instance_" + oldIds[i], null);
            labels[i] = saved.getString("label_" + oldIds[i], context.getString(R.string.widget_choose));
        }
        SharedPreferences.Editor editor = saved.edit();
        for (int id : oldIds) editor.remove("instance_" + id).remove("label_" + id);
        for (int i = 0; i < oldIds.length && i < newIds.length; i++) {
            if (roots[i] != null) editor.putString("instance_" + newIds[i], roots[i])
                    .putString("label_" + newIds[i], labels[i]);
        }
        editor.apply();
        for (int id : newIds) {
            Bundle options = new Bundle();
            options.putBoolean(AppWidgetManager.OPTION_APPWIDGET_RESTORE_COMPLETED, true);
            AppWidgetManager.getInstance(context).updateAppWidgetOptions(id, options);
            update(context, id);
        }
    }
}
