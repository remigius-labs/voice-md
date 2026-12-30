package local.voicemd;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.os.SystemClock;
import android.view.View;

/** The last few seconds of volume as moving bars, newest on the right. */
final class WaveView extends View {
    static final int STEP_MS = 50;
    private static final int SIZE = 256;
    // Written by the mic thread
    private static final float[] levels = new float[SIZE];
    private static volatile int count;
    private static volatile long at;

    private final Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final float dp;

    WaveView(Context c) {
        super(c);
        dp = getResources().getDisplayMetrics().density;
        setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_NO);
    }

    void color(int c) { p.setColor(c); invalidate(); }

    static void reset() { count = 0; }

    static void add(float level) {
        levels[count % SIZE] = level;
        at = SystemClock.elapsedRealtime();
        count++;
    }

    @Override protected void onDraw(Canvas c) {
        float bar = 3 * dp, step = 6 * dp, mid = getHeight() / 2f, max = getHeight() / 2f - 2 * dp;
        int n = count;
        float slide = RecService.recording ? Math.min(1f, (SystemClock.elapsedRealtime() - at) / (float) STEP_MS) : 1f;
        int bars = Math.min(SIZE - 2, (int) (getWidth() / step) + 1);
        for (int i = 0; i < bars; i++) {
            int k = n - 1 - i;
            float h = bar / 2 + (k >= 0 ? levels[k % SIZE] : 0) * (max - bar / 2);
            if (i == 0) h = bar / 2 + (h - bar / 2) * slide;  // the newest grows in
            float x = getWidth() - bar / 2 - (i + slide - 1) * step;
            if (x < bar / 2) break;
            p.setAlpha((int) (255 * Math.min(1f, x / (30 * dp))));
            c.drawRoundRect(x - bar / 2, mid - h, x + bar / 2, mid + h, bar / 2, bar / 2, p);
        }
        if (RecService.recording && !RecService.paused) postInvalidateOnAnimation();
    }
}
