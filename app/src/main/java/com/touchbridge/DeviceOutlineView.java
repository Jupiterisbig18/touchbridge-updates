package com.touchbridge;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.RectF;
import android.util.AttributeSet;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewConfiguration;

import java.util.ArrayList;

/**
 * An outline of the receiving phone's screen.
 *
 * Inside the inner pointer box, a touch moves the pointer directly and a tap
 * clicks; swipes there do nothing. Outside the box (the edge band) touches are
 * recorded with their timing and replayed as one gesture, so swiping near the
 * edges still works for navigation.
 */
public class DeviceOutlineView extends View {
    public interface Listener {
        void onGesture(float[] xs, float[] ys, int[] ts);

        /** Relative pointer movement, normalized to the remote screen. */
        void onPointerMove(float dx, float dy);

        /** Places the pointer at an absolute normalized position. */
        void onPointerSet(float x, float y);

        void onClick();

        /** Dot indices (0..8, row by row) of a drawn pattern. */
        void onPattern(int[] pattern);
    }

    /** Normalized positions of the 3x3 pattern dots on the remote screen. */
    public static final float PATTERN_X_SPACING = 0.30f;
    public static final float PATTERN_Y_SPACING = 0.135f;
    public static final float DEFAULT_PATTERN_CENTER_Y = 0.70f;

    private static final int MAX_POINTS = 512;
    private static final long MIN_SAMPLE_MS = 12L;
    private static final long MIN_MOVE_SEND_MS = 30L;

    private final Paint outlinePaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint screenPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint pointerPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint tracePaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint cursorPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint dotIdlePaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint dotActivePaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final RectF deviceRect = new RectF();
    private final RectF pointerRect = new RectF();
    private final ArrayList<float[]> points = new ArrayList<>();
    private final Path tracePath = new Path();
    private final float density;
    private final float touchSlop;

    private Listener listener;
    private float aspect = 0.46f;
    private float pointerBoxScale = 1f;
    private float patternCenterY = DEFAULT_PATTERN_CENTER_Y;
    private long downTime;
    private long lastSampleTime;
    private long lastMoveSent;
    private float downX;
    private float downY;
    private float lastSentX;
    private float lastSentY;
    private float movedDistance;
    private boolean trackingEdge;
    private boolean trackingPointer;
    private boolean patternMode;
    private boolean fullScreen;
    private boolean trackingPattern;
    private float patternTouchX;
    private float patternTouchY;
    private final ArrayList<Integer> patternDots = new ArrayList<>();
    private float cursorX = 0.5f;
    private float cursorY = 0.5f;
    private boolean cursorVisible;

    public DeviceOutlineView(Context context, AttributeSet attrs) {
        super(context, attrs);
        density = getResources().getDisplayMetrics().density;
        touchSlop = ViewConfiguration.get(context).getScaledTouchSlop();
        outlinePaint.setStyle(Paint.Style.STROKE);
        outlinePaint.setStrokeWidth(2f * density);
        outlinePaint.setColor(context.getColor(R.color.touchpad_alt));
        screenPaint.setStyle(Paint.Style.FILL);
        screenPaint.setColor(0x14FFFFFF);
        pointerPaint.setStyle(Paint.Style.STROKE);
        pointerPaint.setStrokeWidth(1.5f * density);
        pointerPaint.setColor(0x8C60A5FA);
        tracePaint.setStyle(Paint.Style.STROKE);
        tracePaint.setStrokeWidth(3f * density);
        tracePaint.setStrokeCap(Paint.Cap.ROUND);
        tracePaint.setStrokeJoin(Paint.Join.ROUND);
        tracePaint.setColor(context.getColor(R.color.accent));
        cursorPaint.setStyle(Paint.Style.FILL);
        cursorPaint.setColor(context.getColor(R.color.cursor));
        dotIdlePaint.setStyle(Paint.Style.FILL);
        dotIdlePaint.setColor(context.getColor(R.color.text_secondary));
        dotActivePaint.setStyle(Paint.Style.FILL);
        dotActivePaint.setColor(context.getColor(R.color.accent));
    }

    public void setListener(Listener listener) {
        this.listener = listener;
    }

    /** width/height of the remote screen. */
    public void setAspect(float aspect) {
        if (aspect > 0.2f && aspect < 5f) {
            this.aspect = aspect;
            invalidate();
        }
    }

    /** Vertical center of the pattern dots, 0..1 of the screen height. */
    public void setPatternCenterY(float value) {
        this.patternCenterY = Math.max(0.4f, Math.min(0.9f, value));
        invalidate();
    }

    /** Scales the inner pointer box; 1 = default. */
    public void setPointerBoxScale(float scale) {
        this.pointerBoxScale = Math.max(0.5f, Math.min(1.4f, scale));
        invalidate();
    }

    public void setCursor(float x, float y) {
        cursorX = clamp01(x);
        cursorY = clamp01(y);
        cursorVisible = true;
        invalidate();
    }

    /** In pattern mode the pointer box is hidden and a 3x3 dot grid is shown. */
    public void setPatternMode(boolean enabled) {
        patternMode = enabled;
        patternDots.clear();
        trackingPattern = false;
        invalidate();
    }

    /**
     * Full-screen outline: the device rect fills the whole view (normalized
     * coordinates stretch to the view instead of letterboxing by aspect).
     */
    public void setFullScreen(boolean enabled) {
        fullScreen = enabled;
        invalidate();
    }

    public boolean isFullScreen() {
        return fullScreen;
    }

    public void setConnected(boolean connected) {
        if (!connected) {
            cursorVisible = false;
            trackingEdge = false;
            trackingPointer = false;
            points.clear();
        }
        invalidate();
    }

    @Override
    protected void onDraw(Canvas canvas) {
        super.onDraw(canvas);
        computeRects();
        float radius = fullScreen ? 0f : 26f * density;
        canvas.drawRoundRect(deviceRect, radius, radius, screenPaint);
        canvas.drawRoundRect(deviceRect, radius, radius, outlinePaint);
        if (patternMode) {
            drawPattern(canvas);
            return;
        }
        if (pointerRect.width() > 0f) {
            canvas.drawRoundRect(pointerRect, 14f * density, 14f * density, pointerPaint);
        }

        if (trackingEdge && points.size() > 1) {
            tracePath.reset();
            for (int i = 0; i < points.size(); i++) {
                float[] point = points.get(i);
                float px = deviceRect.left + point[0] * deviceRect.width();
                float py = deviceRect.top + point[1] * deviceRect.height();
                if (i == 0) {
                    tracePath.moveTo(px, py);
                } else {
                    tracePath.lineTo(px, py);
                }
            }
            canvas.drawPath(tracePath, tracePaint);
        }

        if (cursorVisible) {
            float px = deviceRect.left + cursorX * deviceRect.width();
            float py = deviceRect.top + cursorY * deviceRect.height();
            canvas.drawCircle(px, py, 7f * density, cursorPaint);
        }
    }

    private void drawPattern(Canvas canvas) {
        for (int i = 0; i < 9; i++) {
            float px = patternDotX(i);
            float py = patternDotY(i);
            boolean active = patternDots.contains(i);
            canvas.drawCircle(px, py, (active ? 8f : 6f) * density,
                    active ? dotActivePaint : dotIdlePaint);
        }
        for (int i = 0; i < patternDots.size(); i++) {
            int dot = patternDots.get(i);
            if (i == 0) {
                tracePath.reset();
                tracePath.moveTo(patternDotX(dot), patternDotY(dot));
            } else {
                tracePath.lineTo(patternDotX(dot), patternDotY(dot));
            }
        }
        if (trackingPattern && !patternDots.isEmpty()) {
            int last = patternDots.get(patternDots.size() - 1);
            tracePath.lineTo(patternTouchX, patternTouchY);
            canvas.drawLine(patternDotX(last), patternDotY(last),
                    patternTouchX, patternTouchY, tracePaint);
        }
        canvas.drawPath(tracePath, tracePaint);
    }

    private float patternDotX(int index) {
        return deviceRect.left + (0.5f + (index % 3 - 1) * PATTERN_X_SPACING) * deviceRect.width();
    }

    private float patternDotY(int index) {
        return deviceRect.top + (patternCenterY + (index / 3 - 1) * PATTERN_Y_SPACING) * deviceRect.height();
    }

    private void addNearestPatternDot(float x, float y) {
        // Only dots the finger genuinely reaches join the pattern. A larger
        // radius made the line snap to dots the user never touched.
        float bestDistance = 26f * density;
        int best = -1;
        for (int i = 0; i < 9; i++) {
            float distance = (float) Math.hypot(x - patternDotX(i), y - patternDotY(i));
            if (distance < bestDistance) {
                bestDistance = distance;
                best = i;
            }
        }
        if (best >= 0 && !patternDots.contains(best)) {
            if (!patternDots.isEmpty()) {
                int middle = middleDot(patternDots.get(patternDots.size() - 1), best);
                if (middle >= 0 && !patternDots.contains(middle)) {
                    patternDots.add(middle);
                }
            }
            patternDots.add(best);
        }
    }

    /** Dot directly between two dots, or -1 when there is none (e.g. knight moves). */
    private static int middleDot(int from, int to) {
        int fromX = from % 3;
        int fromY = from / 3;
        int toX = to % 3;
        int toY = to / 3;
        if ((fromX + toX) % 2 != 0 || (fromY + toY) % 2 != 0) {
            return -1;
        }
        int middleX = (fromX + toX) / 2;
        int middleY = (fromY + toY) / 2;
        if (middleX == fromX && middleY == fromY) {
            return -1;
        }
        return middleY * 3 + middleX;
    }

    @Override
    public boolean onTouchEvent(MotionEvent event) {
        float x = event.getX();
        float y = event.getY();
        if (patternMode) {
            patternTouchX = x;
            patternTouchY = y;
            switch (event.getActionMasked()) {
                case MotionEvent.ACTION_DOWN:
                    computeRects();
                    if (!deviceRect.contains(x, y)) {
                        return false;
                    }
                    trackingPattern = true;
                    patternDots.clear();
                    addNearestPatternDot(x, y);
                    invalidate();
                    return true;
                case MotionEvent.ACTION_MOVE:
                    if (trackingPattern) {
                        addNearestPatternDot(x, y);
                        invalidate();
                    }
                    return true;
                case MotionEvent.ACTION_UP:
                case MotionEvent.ACTION_CANCEL:
                    if (!trackingPattern) {
                        return false;
                    }
                    trackingPattern = false;
                    invalidate();
                    if (event.getActionMasked() == MotionEvent.ACTION_UP
                            && listener != null && patternDots.size() >= 2) {
                        int[] result = new int[patternDots.size()];
                        for (int i = 0; i < result.length; i++) {
                            result[i] = patternDots.get(i);
                        }
                        listener.onPattern(result);
                    }
                    return true;
                default:
                    return super.onTouchEvent(event);
            }
        }
        switch (event.getActionMasked()) {
            case MotionEvent.ACTION_DOWN:
                computeRects();
                downX = x;
                downY = y;
                movedDistance = 0f;
                if (pointerRect.contains(x, y)) {
                    // A touch here never moves the pointer by itself: only a drag
                    // moves it, and a tap clicks where the pointer already is.
                    trackingPointer = true;
                    trackingEdge = false;
                    lastMoveSent = 0L;
                    lastSentX = x;
                    lastSentY = y;
                    return true;
                }
                if (deviceRect.contains(x, y)) {
                    trackingEdge = true;
                    trackingPointer = false;
                    points.clear();
                    downTime = event.getEventTime();
                    lastSampleTime = downTime;
                    addPoint(x, y, 0);
                    // Bring the pointer to where the gesture starts, so a swipe can
                    // begin anywhere without tapping there first.
                    placePointer(x, y);
                    invalidate();
                    return true;
                }
                return false;

            case MotionEvent.ACTION_MOVE:
                movedDistance = Math.max(movedDistance,
                        (float) Math.hypot(x - downX, y - downY));
                if (trackingPointer) {
                    long now = event.getEventTime();
                    if (movedDistance >= touchSlop && now - lastMoveSent >= MIN_MOVE_SEND_MS) {
                        lastMoveSent = now;
                        sendPointerDelta(x, y);
                    }
                    return true;
                }
                if (trackingEdge) {
                    long now = event.getEventTime();
                    if (now - lastSampleTime >= MIN_SAMPLE_MS || points.size() < 2) {
                        lastSampleTime = now;
                        addPoint(x, y, (int) (now - downTime));
                        cursorX = clamp01((x - deviceRect.left) / Math.max(1f, deviceRect.width()));
                        cursorY = clamp01((y - deviceRect.top) / Math.max(1f, deviceRect.height()));
                        cursorVisible = true;
                        invalidate();
                    }
                    return true;
                }
                return false;

            case MotionEvent.ACTION_UP:
            case MotionEvent.ACTION_CANCEL:
                if (trackingPointer) {
                    trackingPointer = false;
                    if (event.getActionMasked() == MotionEvent.ACTION_UP
                            && movedDistance < touchSlop && listener != null) {
                        listener.onClick();
                    }
                    return true;
                }
                if (trackingEdge) {
                    addPoint(x, y, (int) Math.max(1L, event.getEventTime() - downTime));
                    trackingEdge = false;
                    invalidate();
                    if (listener != null && points.size() > 0) {
                        int count = points.size();
                        float[] xs = new float[count];
                        float[] ys = new float[count];
                        int[] ts = new int[count];
                        for (int i = 0; i < count; i++) {
                            float[] point = points.get(i);
                            xs[i] = point[0];
                            ys[i] = point[1];
                            ts[i] = (int) point[2];
                        }
                        listener.onGesture(xs, ys, ts);
                    }
                    points.clear();
                    return true;
                }
                return false;

            default:
                return super.onTouchEvent(event);
        }
    }

    private void placePointer(float x, float y) {
        float nx = clamp01((x - deviceRect.left) / Math.max(1f, deviceRect.width()));
        float ny = clamp01((y - deviceRect.top) / Math.max(1f, deviceRect.height()));
        cursorX = nx;
        cursorY = ny;
        cursorVisible = true;
        if (listener != null) {
            listener.onPointerSet(nx, ny);
        }
    }

    private void sendPointerDelta(float x, float y) {
        if (listener == null || pointerRect.width() <= 0f || pointerRect.height() <= 0f) {
            return;
        }
        float dx = (x - lastSentX) / pointerRect.width();
        float dy = (y - lastSentY) / pointerRect.height();
        lastSentX = x;
        lastSentY = y;
        if (dx == 0f && dy == 0f) {
            return;
        }
        listener.onPointerMove(dx, dy);
        cursorX = clamp01(cursorX + dx);
        cursorY = clamp01(cursorY + dy);
        cursorVisible = true;
        invalidate();
    }

    private void addPoint(float x, float y, int timeMs) {
        if (points.size() >= MAX_POINTS) {
            return;
        }
        float nx = clamp01((x - deviceRect.left) / Math.max(1f, deviceRect.width()));
        float ny = clamp01((y - deviceRect.top) / Math.max(1f, deviceRect.height()));
        points.add(new float[]{nx, ny, timeMs});
    }

    private void computeRects() {
        if (fullScreen) {
            deviceRect.set(0f, 0f, getWidth(), getHeight());
            if (deviceRect.width() <= 0f || deviceRect.height() <= 0f) {
                pointerRect.set(0f, 0f, 0f, 0f);
                return;
            }
        } else {
            float padding = 18f * density;
            float availableWidth = getWidth() - padding * 2f;
            float availableHeight = getHeight() - padding * 2f;
            if (availableWidth <= 0f || availableHeight <= 0f) {
                deviceRect.set(0f, 0f, 0f, 0f);
                pointerRect.set(0f, 0f, 0f, 0f);
                return;
            }
            float width = availableHeight * aspect;
            float height = availableHeight;
            if (width > availableWidth) {
                width = availableWidth;
                height = availableWidth / aspect;
            }
            float left = (getWidth() - width) / 2f;
            float top = (getHeight() - height) / 2f;
            deviceRect.set(left, top, left + width, top + height);
        }

        // Pointer box: centered horizontally, its center above the device center,
        // leaving a wider band at the bottom for swipe gestures.
        float pointerWidth = deviceRect.width() * 0.76f * pointerBoxScale;
        float pointerHeight = deviceRect.height() * 0.46f * pointerBoxScale;
        float pointerLeft = deviceRect.centerX() - pointerWidth / 2f;
        float pointerTop = deviceRect.top + deviceRect.height() * 0.42f - pointerHeight / 2f;
        pointerRect.set(pointerLeft, pointerTop,
                pointerLeft + pointerWidth, pointerTop + pointerHeight);
    }

    private static float clamp01(float value) {
        return Math.max(0f, Math.min(1f, value));
    }
}
