package local.voicemd;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.drawable.Drawable;
import android.os.SystemClock;
import android.view.HapticFeedbackConstants;
import android.view.View;

/** Tap to record. */
final class MicView extends View {
    private final Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Drawable mic;
    private final float dp;
    private final Runnable start;
    private long last;

    MicView(Context c, Runnable start) {
        super(c);
        this.start = start;
        dp = getResources().getDisplayMetrics().density;
        mic = c.getDrawable(R.drawable.mic).mutate();
        mic.setTint(0xFFFFFFFF);
        setClickable(true);
        setContentDescription("Record");
    }

    void color(int c) { p.setColor(c); invalidate(); }

    /** Ignores taps for a moment: the button under the finger just changed. */
    void rest() { last = SystemClock.elapsedRealtime(); }

    @Override protected void onMeasure(int w, int h) { setMeasuredDimension((int) (104 * dp), (int) (104 * dp)); }

    @Override protected void onDraw(Canvas c) {
        float x = getWidth() / 2f, y = getHeight() / 2f;
        c.drawCircle(x, y, 34 * dp, p);
        int s = (int) (15 * dp);
        mic.setBounds((int) x - s, (int) y - s, (int) x + s, (int) y + s);
        mic.draw(c);
    }

    @Override public boolean performClick() {
        super.performClick();
        if (SystemClock.elapsedRealtime() - last < 400) return true;
        rest();
        performHapticFeedback(HapticFeedbackConstants.LONG_PRESS);
        start.run();
        return true;
    }
}
