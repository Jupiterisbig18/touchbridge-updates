package com.touchbridge;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Path;
import android.util.AttributeSet;
import android.view.MotionEvent;
import android.view.View;

import java.util.ArrayList;

/** A 3x3 dot grid for drawing a pattern, like an Android pattern lock. */
public class PatternDotsView extends View {
    private static final int SIZE = 3;

    private final Paint dotPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint activePaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint linePaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Path linePath = new Path();
    private final ArrayList<Integer> pattern = new ArrayList<>();
    private final float[] xs = new float[SIZE * SIZE];
    private final float[] ys = new float[SIZE * SIZE];
    private final float density;

    private float touchX;
    private float touchY;
    private boolean tracking;

    public PatternDotsView(Context context) {
        this(context, null);
    }

    public PatternDotsView(Context context, AttributeSet attrs) {
        super(context, attrs);
        density = getResources().getDisplayMetrics().density;
        dotPaint.setStyle(Paint.Style.FILL);
        dotPaint.setColor(context.getColor(R.color.text_secondary));
        activePaint.setStyle(Paint.Style.FILL);
        activePaint.setColor(context.getColor(R.color.accent));
        linePaint.setStyle(Paint.Style.STROKE);
        linePaint.setStrokeWidth(3f * density);
        linePaint.setStrokeCap(Paint.Cap.ROUND);
        linePaint.setStrokeJoin(Paint.Join.ROUND);
        linePaint.setColor(context.getColor(R.color.accent));
    }

    /** Selected dot indices (0..8, row by row). */
    public int[] getPattern() {
        int[] result = new int[pattern.size()];
        for (int i = 0; i < pattern.size(); i++) {
            result[i] = pattern.get(i);
        }
        return result;
    }

    public void clear() {
        pattern.clear();
        tracking = false;
        invalidate();
    }

    @Override
    protected void onMeasure(int widthMeasureSpec, int heightMeasureSpec) {
        int width = MeasureSpec.getSize(widthMeasureSpec);
        int height = Math.round(260f * density);
        if (MeasureSpec.getMode(heightMeasureSpec) != MeasureSpec.UNSPECIFIED) {
            height = Math.min(height, MeasureSpec.getSize(heightMeasureSpec));
        }
        setMeasuredDimension(width, height);
    }

    @Override
    protected void onDraw(Canvas canvas) {
        super.onDraw(canvas);
        layoutDots();
        linePath.reset();
        for (int i = 0; i < pattern.size(); i++) {
            int dot = pattern.get(i);
            if (i == 0) {
                linePath.moveTo(xs[dot], ys[dot]);
            } else {
                linePath.lineTo(xs[dot], ys[dot]);
            }
        }
        if (tracking && !pattern.isEmpty() && touchX > 0) {
            int last = pattern.get(pattern.size() - 1);
            linePath.lineTo(touchX, touchY);
            canvas.drawLine(xs[last], ys[last], touchX, touchY, linePaint);
        }
        canvas.drawPath(linePath, linePaint);
        for (int i = 0; i < xs.length; i++) {
            boolean active = pattern.contains(i);
            float radius = (active ? 11f : 8f) * density;
            canvas.drawCircle(xs[i], ys[i], radius, active ? activePaint : dotPaint);
        }
    }

    private void layoutDots() {
        float margin = 40f * density;
        float width = getWidth() - margin * 2f;
        float height = getHeight() - margin * 2f;
        float stepX = width / (SIZE - 1);
        float stepY = height / (SIZE - 1);
        for (int row = 0; row < SIZE; row++) {
            for (int col = 0; col < SIZE; col++) {
                int index = row * SIZE + col;
                xs[index] = margin + col * stepX;
                ys[index] = margin + row * stepY;
            }
        }
    }

    @Override
    public boolean onTouchEvent(MotionEvent event) {
        touchX = event.getX();
        touchY = event.getY();
        switch (event.getActionMasked()) {
            case MotionEvent.ACTION_DOWN:
                pattern.clear();
                tracking = true;
                addNearestDot();
                invalidate();
                return true;
            case MotionEvent.ACTION_MOVE:
                if (tracking) {
                    addNearestDot();
                    invalidate();
                }
                return true;
            case MotionEvent.ACTION_UP:
            case MotionEvent.ACTION_CANCEL:
                tracking = false;
                invalidate();
                return true;
            default:
                return super.onTouchEvent(event);
        }
    }

    private void addNearestDot() {
        float bestDistance = 40f * density;
        int best = -1;
        for (int i = 0; i < xs.length; i++) {
            float distance = (float) Math.hypot(touchX - xs[i], touchY - ys[i]);
            if (distance < bestDistance) {
                bestDistance = distance;
                best = i;
            }
        }
        if (best >= 0 && !pattern.contains(best)) {
            pattern.add(best);
        }
    }
}
