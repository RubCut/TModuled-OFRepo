package dev.moduled.garland;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.RadialGradient;
import android.graphics.Shader;
import android.view.MotionEvent;
import android.view.View;

/** A transparent, static string of lights. No bitmaps, timers or frame callbacks. */
public final class GarlandView extends View {
    public static final int HEIGHT_DP = 76;
    private static final int[] COLORS = {0xffff5964, 0xffffce68, 0xff5edca3, 0xff73bdff, 0xffffb46b};
    private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Path wire = new Path();
    private final Path bulb = new Path();
    private final float density;
    private Runnable firstDraw;

    public GarlandView(Context context) {
        this(context, null);
    }

    GarlandView(Context context, Runnable firstDraw) {
        super(context);
        this.firstDraw = firstDraw;
        density = getResources().getDisplayMetrics().density;
        setClickable(false);
        setLongClickable(false);
        setFocusable(false);
        setFocusableInTouchMode(false);
        setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_NO);
        setSaveEnabled(false);
    }

    @Override public boolean onTouchEvent(MotionEvent event) { return false; }

    @Override protected void onDraw(Canvas canvas) {
        super.onDraw(canvas);
        float width = getWidth() / density;
        if (width <= 0) return;
        int save = canvas.save();
        canvas.scale(density, density);

        wire.reset();
        int segments = Math.max(2, Math.round(width / 140f));
        float span = width / segments;
        wire.moveTo(-2, 6);
        for (int i = 0; i < segments; i++) {
            float start = span * i;
            wire.cubicTo(start + span * .22f, 35, start + span * .78f, 35, start + span, 6);
        }
        paint.setShader(null);
        paint.setStyle(Paint.Style.STROKE);
        paint.setStrokeCap(Paint.Cap.ROUND);
        paint.setStrokeWidth(3.2f);
        paint.setColor(0x55000000);
        canvas.drawPath(wire, paint);
        paint.setStrokeWidth(1.6f);
        paint.setColor(0xff31594a);
        canvas.drawPath(wire, paint);

        int lights = Math.max(8, Math.round(width / 29f));
        for (int i = 0; i < lights; i++) {
            float x = (i + .5f) * width / lights;
            float t = (x % span) / span;
            float y = 6 + 87 * t * (1 - t);
            drawLight(canvas, x, y, COLORS[i % COLORS.length], (i % 3 - 1) * 8f);
        }
        canvas.restoreToCount(save);
        if (firstDraw != null) {
            Runnable callback = firstDraw;
            firstDraw = null;
            callback.run();
        }
    }

    private void drawLight(Canvas canvas, float x, float y, int color, float angle) {
        int save = canvas.save();
        canvas.translate(x, y);
        canvas.rotate(angle);
        paint.setStyle(Paint.Style.STROKE);
        paint.setStrokeWidth(1.3f);
        paint.setColor(0xff31594a);
        canvas.drawLine(0, 0, 0, 7, paint);
        paint.setStyle(Paint.Style.FILL);
        paint.setShader(new RadialGradient(0, 17, 17,
                new int[]{withAlpha(color, 115), withAlpha(color, 32), Color.TRANSPARENT},
                new float[]{0, .38f, 1}, Shader.TileMode.CLAMP));
        canvas.drawCircle(0, 17, 17, paint);
        paint.setShader(null);
        paint.setColor(0xff274638);
        canvas.drawRoundRect(-3.5f, 5, 3.5f, 11, 1.2f, 1.2f, paint);
        bulb.reset();
        bulb.moveTo(-3, 10);
        bulb.cubicTo(-8, 18, -4, 24, 0, 24);
        bulb.cubicTo(4, 24, 8, 18, 3, 10);
        bulb.close();
        paint.setColor(color);
        canvas.drawPath(bulb, paint);
        paint.setColor(0xb3ffffff);
        canvas.drawOval(-3.2f, 12, -.9f, 18.5f, paint);
        paint.setColor(0xfffff3d6);
        canvas.drawCircle(0, 20, 1.6f, paint);
        canvas.restoreToCount(save);
    }

    private static int withAlpha(int color, int alpha) { return color & 0x00ffffff | alpha << 24; }
}
