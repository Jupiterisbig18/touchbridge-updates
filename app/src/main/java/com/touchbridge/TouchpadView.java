package com.touchbridge;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.os.Handler;
import android.os.Looper;
import android.util.AttributeSet;
import android.view.HapticFeedbackConstants;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewConfiguration;

public class TouchpadView extends View {
    public interface Listener {
        void onMove(float normalizedDx, float normalizedDy);

        void onClick();

        void onLongPress();

        void onScroll(float normalizedDy);

        /** Recorded drag: relative moves with their time offsets, replayed as one stroke. */
        void onDrag(float[] dxs, float[] dys, int[] ts);
    }

    private final Paint hintPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint dotPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint dotRingPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Handler handler = new Handler(Looper.getMainLooper());
    private final float touchSlop;
    private final float density;

    private Listener listener;
    private float lastX;
    private float lastY;
    private float downX;
    private float downY;
    private float totalMove;
    private float scrollLastAverage;
    private float scrollTotal;
    private float dotX;
    private float dotY;
    private int activePointerId = -1;
    private long downTime;
    private boolean moved;
    private boolean scrolling;
    private boolean multiTouch;
    private boolean longPressSent;
    private boolean longPressActive;
    private boolean dotVisible;
    private boolean connected;
    private boolean dragMode;
    private int lastDragTime;
    private final java.util.ArrayList<float[]> dragPoints = new java.util.ArrayList<>();

    private static final long DRAG_HOLD_MS = 1000L;
    private static final int MAX_DRAG_POINTS = 500;

    private final Runnable dragHoldRunnable = () -> {
        if (longPressActive && !moved && !scrolling && !multiTouch) {
            dragMode = true;
            moved = true;
            longPressSent = true;
            dragPoints.clear();
            dragPoints.add(new float[]{0f, 0f, 0f});
            dragPoints.add(new float[]{0f, 0f, (float) DRAG_HOLD_MS});
            lastDragTime = (int) DRAG_HOLD_MS;
            dotVisible = true;
            invalidate();
            performHapticFeedback(HapticFeedbackConstants.LONG_PRESS);
        }
    };

    public TouchpadView(Context context) {
        this(context, null);
    }

    public TouchpadView(Context context, AttributeSet attrs) {
        super(context, attrs);
        density = getResources().getDisplayMetrics().density;
        touchSlop = ViewConfiguration.get(context).getScaledTouchSlop() * 1.15f;
        setFocusable(true);
        setClickable(true);
        hintPaint.setColor(context.getColor(R.color.touchpad_text));
        hintPaint.setTextAlign(Paint.Align.CENTER);
        hintPaint.setTextSize(15f * getResources().getDisplayMetrics().scaledDensity);
        hintPaint.setAlpha(150);
        dotPaint.setColor(context.getColor(R.color.cursor));
        dotPaint.setStyle(Paint.Style.FILL);
        dotRingPaint.setColor(0xFFFFFFFF);
        dotRingPaint.setStyle(Paint.Style.STROKE);
        dotRingPaint.setStrokeWidth(2f * density);
    }

    public void setListener(Listener listener) {
        this.listener = listener;
    }

    public void setConnected(boolean connected) {
        this.connected = connected;
        invalidate();
    }

    @Override
    public boolean onTouchEvent(MotionEvent event) {
        if (!connected) {
            return false;
        }
        switch (event.getActionMasked()) {
            case MotionEvent.ACTION_DOWN:
                activePointerId = event.getPointerId(0);
                lastX = event.getX(0);
                lastY = event.getY(0);
                downX = lastX;
                downY = lastY;
                downTime = event.getEventTime();
                totalMove = 0f;
                moved = false;
                scrolling = false;
                multiTouch = false;
                longPressSent = false;
                longPressActive = true;
                dotX = lastX;
                dotY = lastY;
                dotVisible = true;
                handler.postDelayed(dragHoldRunnable, DRAG_HOLD_MS);
                invalidate();
                return true;

            case MotionEvent.ACTION_POINTER_DOWN:
                if (event.getPointerCount() >= 2) {
                    if (dragMode) {
                        finishDrag(event.getEventTime());
                    }
                    multiTouch = true;
                    scrolling = true;
                    longPressActive = false;
                    handler.removeCallbacks(dragHoldRunnable);
                    scrollTotal = 0f;
                    scrollLastAverage = averageY(event);
                    dotX = averageX(event);
                    dotY = scrollLastAverage;
                    dotVisible = true;
                    invalidate();
                }
                return true;

            case MotionEvent.ACTION_MOVE:
                if (scrolling && event.getPointerCount() >= 2) {
                    float average = averageY(event);
                    float delta = average - scrollLastAverage;
                    if (Math.abs(delta) >= 0.8f) {
                        scrollLastAverage = average;
                        dotX = averageX(event);
                        dotY = average;
                        dotVisible = true;
                        invalidate();
                        scrollTotal += delta;
                    }
                    return true;
                }

                int index = event.findPointerIndex(activePointerId);
                if (index < 0 || index >= event.getPointerCount()) {
                    index = 0;
                }
                float x = event.getX(index);
                float y = event.getY(index);
                float dx = x - lastX;
                float dy = y - lastY;
                if (dragMode) {
                    recordDragPoint(dx, dy, event.getEventTime());
                    lastX = x;
                    lastY = y;
                    dotX = x;
                    dotY = y;
                    dotVisible = true;
                    invalidate();
                    return true;
                }
                if (dx != 0f || dy != 0f) {
                    totalMove += (float) Math.hypot(dx, dy);
                    if (totalMove > touchSlop) {
                        moved = true;
                        longPressActive = false;
                        handler.removeCallbacks(dragHoldRunnable);
                    }
                    lastX = x;
                    lastY = y;
                    dotX = x;
                    dotY = y;
                    dotVisible = true;
                    invalidate();
                    if (listener != null) {
                        listener.onMove(dx / Math.max(1f, getWidth()), dy / Math.max(1f, getHeight()));
                    }
                }
                return true;

            case MotionEvent.ACTION_POINTER_UP:
                if (event.getPointerCount() <= 2) {
                    if (scrolling && scrollTotal != 0f && listener != null) {
                        listener.onScroll(scrollTotal / Math.max(1f, getHeight()));
                    }
                    scrollTotal = 0f;
                    scrolling = false;
                    multiTouch = true;
                    moved = true;
                    longPressActive = false;
                    handler.removeCallbacks(dragHoldRunnable);
                    int remaining = event.getActionIndex() == 0 ? 1 : 0;
                    if (remaining < event.getPointerCount()) {
                        lastX = event.getX(remaining);
                        lastY = event.getY(remaining);
                    }
                }
                return true;

            case MotionEvent.ACTION_UP:
                handler.removeCallbacks(dragHoldRunnable);
                if (dragMode) {
                    finishDrag(event.getEventTime());
                    dotVisible = false;
                    activePointerId = -1;
                    invalidate();
                    return true;
                }
                if (!moved && !scrolling && !multiTouch && !longPressSent) {
                    dotX = event.getX(0);
                    dotY = event.getY(0);
                    dotVisible = true;
                    invalidate();
                    performClick();
                    if (listener != null) {
                        listener.onClick();
                    }
                }
                dotVisible = false;
                longPressActive = false;
                activePointerId = -1;
                invalidate();
                return true;

            case MotionEvent.ACTION_CANCEL:
                handler.removeCallbacks(dragHoldRunnable);
                if (dragMode) {
                    finishDrag(event.getEventTime());
                }
                dotVisible = false;
                longPressActive = false;
                activePointerId = -1;
                invalidate();
                return true;

            default:
                return super.onTouchEvent(event);
        }
    }

    private void recordDragPoint(float dx, float dy, long eventTime) {
        if (dragPoints.size() >= MAX_DRAG_POINTS) {
            return;
        }
        int t = (int) Math.max(1L, eventTime - downTime);
        if (t - lastDragTime < 16 && dragPoints.size() > 2) {
            return;
        }
        lastDragTime = t;
        dragPoints.add(new float[]{
                dx / Math.max(1f, getWidth()),
                dy / Math.max(1f, getHeight()),
                t});
    }

    private void finishDrag(long eventTime) {
        if (dragPoints.isEmpty()) {
            dragMode = false;
            return;
        }
        dragPoints.add(new float[]{0f, 0f, (int) Math.max(1L, eventTime - downTime)});
        int count = dragPoints.size();
        float[] xs = new float[count];
        float[] ys = new float[count];
        int[] ts = new int[count];
        for (int i = 0; i < count; i++) {
            float[] point = dragPoints.get(i);
            xs[i] = point[0];
            ys[i] = point[1];
            ts[i] = (int) point[2];
        }
        dragPoints.clear();
        dragMode = false;
        if (listener != null) {
            listener.onDrag(xs, ys, ts);
        }
    }

    @Override
    public boolean performClick() {
        super.performClick();
        return true;
    }

    @Override
    protected void onDraw(Canvas canvas) {
        super.onDraw(canvas);
        float centerX = getWidth() / 2f;
        float centerY = getHeight() / 2f;
        if (!connected) {
            canvas.drawText("Connect to a phone", centerX, centerY - 8f * density, hintPaint);
            canvas.drawText("to start controlling", centerX, centerY + 14f * density, hintPaint);
            return;
        }
        canvas.drawText("Drag to move", centerX, centerY - 26f * density, hintPaint);
        canvas.drawText("Tap to click", centerX, centerY - 6f * density, hintPaint);
        canvas.drawText("Hold 1s, then drag", centerX, centerY + 14f * density, hintPaint);
        canvas.drawText("Two fingers to scroll", centerX, centerY + 34f * density, hintPaint);

        if (dotVisible) {
            float radius = 13f * density;
            canvas.drawCircle(dotX, dotY, radius, dotPaint);
            canvas.drawCircle(dotX, dotY, radius, dotRingPaint);
            canvas.drawCircle(dotX, dotY, 3f * density, dotRingPaint);
        }
    }

    private static float averageY(MotionEvent event) {
        float sum = 0f;
        for (int i = 0; i < event.getPointerCount(); i++) {
            sum += event.getY(i);
        }
        return sum / Math.max(1, event.getPointerCount());
    }

    private static float averageX(MotionEvent event) {
        float sum = 0f;
        for (int i = 0; i < event.getPointerCount(); i++) {
            sum += event.getX(i);
        }
        return sum / Math.max(1, event.getPointerCount());
    }
}
