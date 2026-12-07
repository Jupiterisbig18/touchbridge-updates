package com.touchbridge;

import android.accessibilityservice.AccessibilityService;
import android.accessibilityservice.GestureDescription;
import android.content.Context;
import android.content.res.Configuration;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.PixelFormat;
import android.graphics.Rect;
import android.os.Handler;
import android.os.Looper;
import android.os.PowerManager;
import android.view.Gravity;
import android.view.View;
import android.view.WindowManager;
import android.view.accessibility.AccessibilityEvent;

public class ReceiverAccessibilityService extends AccessibilityService {
    private static volatile ReceiverAccessibilityService instance;

    private final Handler mainHandler = new Handler(Looper.getMainLooper());
    private WindowManager windowManager;
    private CursorView cursorView;
    private WindowManager.LayoutParams cursorParams;
    private int cursorSize;
    private int screenWidth;
    private int screenHeight;
    private float cursorX;
    private float cursorY;
    private boolean overlayAdded;

    private static final long IDLE_HIDE_MS = 8000L;
    private final Runnable idleHideRunnable = this::removeOverlay;

    public static boolean isConnected() {
        return instance != null;
    }

    public static ReceiverAccessibilityService get() {
        return instance;
    }

    @Override
    protected void onServiceConnected() {
        super.onServiceConnected();
        instance = this;
        updateScreenBounds();
        cursorX = screenWidth / 2f;
        cursorY = screenHeight / 2f;
        // The pointer overlay is created only when a controller connects.
    }

    /** Shows the pointer. Called when a controller connects. */
    public void showCursor() {
        mainHandler.post(() -> {
            createOverlay();
            updateOverlayPosition();
            restartIdleTimer();
        });
    }

    /** Hides the pointer. Called when the controller disconnects. */
    public void hideCursor() {
        mainHandler.post(this::removeOverlay);
    }

    @Override
    public void onAccessibilityEvent(AccessibilityEvent event) {
        // No screen content is read. The service only injects gestures.
    }

    @Override
    public void onConfigurationChanged(Configuration newConfig) {
        super.onConfigurationChanged(newConfig);
        float oldWidth = screenWidth;
        float oldHeight = screenHeight;
        updateScreenBounds();
        if (oldWidth > 0f && oldHeight > 0f && screenWidth > 0 && screenHeight > 0) {
            cursorX = cursorX / oldWidth * screenWidth;
            cursorY = cursorY / oldHeight * screenHeight;
        }
        cursorX = clamp(cursorX, 0f, screenWidth - 1f);
        cursorY = clamp(cursorY, 0f, screenHeight - 1f);
        updateOverlayPosition();
    }

    @Override
    public void onInterrupt() {
        // Nothing to interrupt.
    }

    @Override
    public boolean onUnbind(android.content.Intent intent) {
        instance = null;
        removeOverlay();
        return super.onUnbind(intent);
    }

    @Override
    public void onDestroy() {
        instance = null;
        removeOverlay();
        super.onDestroy();
    }

    public void moveCursor(float normalizedDx, float normalizedDy) {
        mainHandler.post(() -> {
            cursorX += normalizedDx * screenWidth;
            cursorY += normalizedDy * screenHeight;
            cursorX = clamp(cursorX, 0f, screenWidth - 1f);
            cursorY = clamp(cursorY, 0f, screenHeight - 1f);
            pokeCursorVisible();
        });
    }

    /** Moves the pointer to an absolute normalized position. */
    public void moveCursorTo(float normalizedX, float normalizedY) {
        mainHandler.post(() -> {
            cursorX = clamp(normalizedX, 0f, 1f) * screenWidth;
            cursorY = clamp(normalizedY, 0f, 1f) * screenHeight;
            cursorX = clamp(cursorX, 0f, screenWidth - 1f);
            cursorY = clamp(cursorY, 0f, screenHeight - 1f);
            pokeCursorVisible();
        });
    }

    public void click() {
        mainHandler.post(() -> {
            pokeCursorVisible();
            pulseCursor();
            dispatchTap(cursorX, cursorY, 70L);
        });
    }

    public void longPress() {
        mainHandler.post(() -> {
            pokeCursorVisible();
            pulseCursor();
            dispatchTap(cursorX, cursorY, 720L);
        });
    }

    public void scroll(float normalizedDy) {
        mainHandler.post(() -> {
            pokeCursorVisible();
            float distance = normalizedDy * screenHeight * 1.55f;
            if (Math.abs(distance) < 48f) {
                distance = Math.signum(normalizedDy) * screenHeight * 0.18f;
            }
            float startY = clamp(cursorY, 40f, screenHeight - 40f);
            float endY = clamp(startY + distance, 40f, screenHeight - 40f);
            if (Math.abs(endY - startY) < 32f) {
                endY = clamp(startY + (normalizedDy < 0 ? -1f : 1f) * screenHeight * 0.18f,
                        40f, screenHeight - 40f);
            }
            Path path = new Path();
            path.moveTo(cursorX, startY);
            path.lineTo(cursorX, endY);
            dispatchPath(path, 190L);
        });
    }

    /**
     * Replays a recorded gesture: normalized points with their time offsets.
     * Works for taps, drags (press, hold, move, release) and swipes.
     */
    public void gesturePath(float[] xs, float[] ys, int[] ts) {
        mainHandler.post(() -> {
            if (xs.length == 0) {
                return;
            }
            Path path = new Path();
            float firstX = clamp(xs[0] * screenWidth, 1f, screenWidth - 2f);
            float firstY = clamp(ys[0] * screenHeight, 1f, screenHeight - 2f);
            path.moveTo(firstX, firstY);
            for (int i = 1; i < xs.length; i++) {
                path.lineTo(clamp(xs[i] * screenWidth, 1f, screenWidth - 2f),
                        clamp(ys[i] * screenHeight, 1f, screenHeight - 2f));
            }
            long duration = Math.max(24L, Math.min(60000L, ts[ts.length - 1]));
            cursorX = clamp(xs[xs.length - 1] * screenWidth, 0f, screenWidth - 1f);
            cursorY = clamp(ys[ys.length - 1] * screenHeight, 0f, screenHeight - 1f);
            pokeCursorVisible();
            pulseCursor();
            dispatchPath(path, duration);
        });
    }

    /** Types text into the currently focused editable field. */
    public void typeText(String text) {
        mainHandler.post(() -> {
            try {
                android.view.accessibility.AccessibilityNodeInfo root = getRootInActiveWindow();
                if (root == null) {
                    return;
                }
                android.view.accessibility.AccessibilityNodeInfo focus =
                        root.findFocus(android.view.accessibility.AccessibilityNodeInfo.FOCUS_INPUT);
                if (focus == null || !focus.isEditable()) {
                    return;
                }
                android.os.Bundle args = new android.os.Bundle();
                args.putCharSequence(
                        android.view.accessibility.AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE,
                        text);
                focus.performAction(
                        android.view.accessibility.AccessibilityNodeInfo.ACTION_SET_TEXT, args);
            } catch (Throwable ignored) {
            }
        });
    }

    /** Replays a drag starting at the pointer: relative moves with their timing. */
    public void dragPath(float[] dxs, float[] dys, int[] ts) {
        mainHandler.post(() -> {
            if (dxs.length == 0) {
                return;
            }
            float x = clamp(cursorX, 1f, screenWidth - 2f);
            float y = clamp(cursorY, 1f, screenHeight - 2f);
            Path path = new Path();
            path.moveTo(x, y);
            for (int i = 0; i < dxs.length; i++) {
                x = clamp(x + dxs[i] * screenWidth, 1f, screenWidth - 2f);
                y = clamp(y + dys[i] * screenHeight, 1f, screenHeight - 2f);
                path.lineTo(x, y);
            }
            cursorX = x;
            cursorY = y;
            pokeCursorVisible();
            pulseCursor();
            long duration = Math.max(24L, Math.min(60000L, ts[ts.length - 1]));
            dispatchPath(path, duration);
        });
    }

    public void globalAction(int action) {
        performGlobalAction(action);
    }

    @SuppressWarnings("deprecation")
    public void wakeScreen() {
        try {
            PowerManager powerManager = (PowerManager) getSystemService(Context.POWER_SERVICE);
            if (powerManager != null) {
                PowerManager.WakeLock wakeLock = powerManager.newWakeLock(
                        PowerManager.SCREEN_BRIGHT_WAKE_LOCK
                                | PowerManager.ACQUIRE_CAUSES_WAKEUP
                                | PowerManager.ON_AFTER_RELEASE,
                        "TouchBridge:WakeScreen");
                wakeLock.acquire(12000L);
            }
        } catch (Throwable ignored) {
        }
    }

    private void dispatchTap(float x, float y, long duration) {
        float safeX = clamp(x, 1f, screenWidth - 2f);
        float safeY = clamp(y, 1f, screenHeight - 2f);
        Path path = new Path();
        path.moveTo(safeX, safeY);
        path.lineTo(safeX + 0.5f, safeY + 0.5f);
        dispatchPath(path, duration);
    }

    private void dispatchPath(Path path, long duration) {
        try {
            GestureDescription.StrokeDescription stroke =
                    new GestureDescription.StrokeDescription(path, 0L, duration);
            GestureDescription gesture = new GestureDescription.Builder()
                    .addStroke(stroke)
                    .build();
            dispatchGesture(gesture, null, null);
        } catch (Throwable ignored) {
            // Some OEMs temporarily reject gestures while a secure window is focused.
        }
    }

    private void createOverlay() {
        if (overlayAdded) {
            return;
        }
        if (windowManager == null) {
            windowManager = (WindowManager) getSystemService(Context.WINDOW_SERVICE);
        }
        if (windowManager == null) {
            return;
        }
        cursorSize = Math.round(28f * getResources().getDisplayMetrics().density);
        cursorView = new CursorView(this);
        cursorParams = new WindowManager.LayoutParams(
                cursorSize,
                cursorSize,
                WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE
                        | WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE
                        | WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN
                        | WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
                PixelFormat.TRANSLUCENT);
        cursorParams.gravity = Gravity.TOP | Gravity.START;
        cursorParams.x = (int) (cursorX - cursorSize / 2f);
        cursorParams.y = (int) (cursorY - cursorSize / 2f);
        try {
            windowManager.addView(cursorView, cursorParams);
            overlayAdded = true;
        } catch (Throwable ignored) {
            cursorView = null;
            cursorParams = null;
        }
    }

    /** Shows the pointer if it was idle-hidden and restarts the 8s idle timer. */
    private void pokeCursorVisible() {
        if (!overlayAdded) {
            createOverlay();
        }
        updateOverlayPosition();
        restartIdleTimer();
    }

    private void restartIdleTimer() {
        mainHandler.removeCallbacks(idleHideRunnable);
        if (overlayAdded) {
            mainHandler.postDelayed(idleHideRunnable, IDLE_HIDE_MS);
        }
    }

    private void updateOverlayPosition() {
        if (!overlayAdded || cursorView == null || cursorParams == null) {
            return;
        }
        cursorParams.x = (int) (cursorX - cursorSize / 2f);
        cursorParams.y = (int) (cursorY - cursorSize / 2f);
        try {
            windowManager.updateViewLayout(cursorView, cursorParams);
        } catch (Throwable ignored) {
        }
    }

    private void pulseCursor() {
        if (cursorView == null) {
            return;
        }
        cursorView.setPressedState(true);
        mainHandler.postDelayed(() -> {
            if (cursorView != null) {
                cursorView.setPressedState(false);
            }
        }, 140L);
    }

    private void removeOverlay() {
        mainHandler.removeCallbacks(idleHideRunnable);
        if (overlayAdded && cursorView != null && windowManager != null) {
            try {
                windowManager.removeView(cursorView);
            } catch (Throwable ignored) {
            }
        }
        overlayAdded = false;
        cursorView = null;
        cursorParams = null;
    }

    private void updateScreenBounds() {
        if (windowManager == null) {
            windowManager = (WindowManager) getSystemService(Context.WINDOW_SERVICE);
        }
        if (windowManager != null) {
            try {
                Rect bounds = windowManager.getMaximumWindowMetrics().getBounds();
                if (bounds.width() > 0 && bounds.height() > 0) {
                    screenWidth = bounds.width();
                    screenHeight = bounds.height();
                    return;
                }
            } catch (Throwable ignored) {
            }
        }
        screenWidth = getResources().getDisplayMetrics().widthPixels;
        screenHeight = getResources().getDisplayMetrics().heightPixels;
    }

    private static float clamp(float value, float min, float max) {
        return Math.max(min, Math.min(max, value));
    }

    private static final class CursorView extends View {
        private static final int COLOR_IDLE = 0x3DFFFFFF;
        private static final int COLOR_PRESSED = 0x8C60A5FA;

        private final Paint fillPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private boolean pressed;

        CursorView(Context context) {
            super(context);
            fillPaint.setStyle(Paint.Style.FILL);
            fillPaint.setColor(COLOR_IDLE);
        }

        void setPressedState(boolean pressed) {
            this.pressed = pressed;
            invalidate();
        }

        @Override
        protected void onDraw(Canvas canvas) {
            super.onDraw(canvas);
            float cx = getWidth() / 2f;
            float cy = getHeight() / 2f;
            float radius = Math.min(cx, cy) - 2f * getResources().getDisplayMetrics().density;
            fillPaint.setColor(pressed ? COLOR_PRESSED : COLOR_IDLE);
            canvas.drawCircle(cx, cy, pressed ? radius * 1.1f : radius, fillPaint);
        }
    }
}
