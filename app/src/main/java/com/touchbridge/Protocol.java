package com.touchbridge;

import java.util.UUID;

public final class Protocol {
    public static final UUID SERVICE_UUID = UUID.fromString("6f2d7d4a-9c31-4f7b-8a2e-2b9c5f0d7e11");
    public static final String SERVICE_NAME = "TouchBridge";
    public static final int VERSION = 2;

    public static final byte CMD_HELLO = 1;
    public static final byte CMD_WELCOME = 2;
    public static final byte CMD_MOVE = 3;
    public static final byte CMD_CLICK = 4;
    public static final byte CMD_LONG_PRESS = 5;
    public static final byte CMD_SCROLL = 6;
    public static final byte CMD_KEY = 7;
    public static final byte CMD_PING = 8;
    public static final byte CMD_PONG = 9;
    public static final byte CMD_WAKE = 10;
    /** int count, then count x (float x, float y, int timeMs). Replayed as one gesture. */
    public static final byte CMD_GESTURE = 11;
    /** Receiver -> controller: float x, float y of the pointer after a gesture. */
    public static final byte CMD_CURSOR = 12;
    /** Receiver -> controller: UTF string, the receiver's sound-rescue PIN. */
    public static final byte CMD_RESCUE_PIN = 13;
    /** float x, float y (0..1): move the pointer to an absolute position. */
    public static final byte CMD_MOVE_ABS = 14;
    /** UTF string: type text into the focused field. */
    public static final byte CMD_TEXT = 15;
    /** int count, then count x (float dx, float dy, int timeMs): a drag from the pointer. */
    public static final byte CMD_DRAG = 16;
    /**
     * Receiver -> controller (only when the client negotiated protocol v2 in
     * HELLO, so older clients never desync): int percent, int pluggedFlags,
     * int voltageMv, long energyCounterNwh (-1/Long.MIN_VALUE if unsupported).
     */
    public static final byte CMD_BATTERY = 17;

    public static final byte KEY_BACK = 1;
    public static final byte KEY_HOME = 2;
    public static final byte KEY_RECENTS = 3;
    public static final byte KEY_NOTIFICATIONS = 4;

    private Protocol() {
    }
}
