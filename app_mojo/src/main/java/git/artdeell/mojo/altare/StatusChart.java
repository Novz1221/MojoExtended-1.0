package git.artdeell.mojo.altare;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.view.View;
import java.util.List;
import git.artdeell.mojo.R;

final class StatusChart extends View {
    private final List<MinecraftStatus> samples;
    private final boolean players;
    private final int accent;
    private final float density;
    private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final String title;
    private String current;
    boolean loading;

    StatusChart(Context context, List<MinecraftStatus> samples, boolean players, int accent) {
        super(context);
        this.samples = samples;
        this.players = players;
        this.accent = accent;
        density = getResources().getDisplayMetrics().density;
        title = context.getString(players ? R.string.srv_players : R.string.srv_response);
        refresh(false);
    }

    void refresh(boolean motion) {
        MinecraftStatus last = samples.isEmpty() ? null : samples.get(samples.size() - 1);
        current = value(last) < 0 ? "—" : players ? last.online + " / " + (last.max < 0 ? "?" : last.max) : last.response + " ms";
        setContentDescription(title + ": " + current);
        invalidate();
        if (motion) {
            setAlpha(.72f);
            animate().alpha(1f).setDuration(220).start();
        }
    }

    private long value(MinecraftStatus status) {
        return status == null ? -1 : players ? status.online : status.response;
    }

    @Override protected void onDraw(Canvas canvas) {
        super.onDraw(canvas);
        float w = getWidth() / density;
        canvas.save();
        canvas.scale(density, density);
        paint.setColor(0xffc1ccdd);
        paint.setTextSize(13);
        canvas.drawText(title, 14, 23, paint);
        paint.setColor(accent);
        paint.setTextSize(20);
        if (paint.measureText(current) > w - 28) paint.setTextSize(15);
        canvas.drawText(current, 14, 49, paint);
        long high = 1;
        for (MinecraftStatus item : samples) high = Math.max(high, value(item));
        float previous = -1;
        float dx = (w - 28) / Math.max(1, samples.size() - 1);
        paint.setStrokeWidth(2);
        for (int i = 0; i < samples.size(); i++) {
            long n = value(samples.get(i));
            if (n < 0) { previous = -1; continue; }
            float x = 14 + dx * i;
            float y = 90 - 26f * n / high;
            if (previous >= 0) canvas.drawLine(x - dx, previous, x, y, paint);
            canvas.drawCircle(x, y, i == samples.size() - 1 ? 3 : 1.5f, paint);
            previous = y;
        }
        canvas.restore();
    }
}
