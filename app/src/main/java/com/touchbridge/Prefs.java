package com.touchbridge;

import android.content.Context;
import android.content.SharedPreferences;

import java.security.SecureRandom;

public final class Prefs {
    private static final String FILE = "touchbridge";
    private static final String KEY_RESCUE_PIN = "rescue_pin";
    private static final String KEY_SOUND_RESCUE = "sound_rescue";
    private static final String KEY_RECEIVER_ENABLED = "receiver_enabled";
    private static final String KEY_LAST_DEVICE = "last_device";
    private static final String KEY_SENSITIVITY = "sensitivity";
    private static final String KEY_UPDATE_URL = "update_url";
    private static final String KEY_REMOTE_PIN = "remote_rescue_pin";
    private static final String KEY_POINTER_BOX = "pointer_box_scale";
    private static final String KEY_PATTERN_Y = "pattern_center_y";
    private static final String KEY_PATTERN_PRESET_1 = "pattern_preset_1";
    private static final String KEY_PATTERN_PRESET_2 = "pattern_preset_2";
    private static final String KEY_LAST_UPDATE_CHECK = "last_update_check_ms";
    private static final String KEY_UPDATE_READY_VC = "update_ready_version_code";

    private Prefs() {
    }

    private static SharedPreferences prefs(Context context) {
        return context.getSharedPreferences(FILE, Context.MODE_PRIVATE);
    }

    public static String getRescuePin(Context context) {
        SharedPreferences p = prefs(context);
        String pin = p.getString(KEY_RESCUE_PIN, null);
        if (pin == null || pin.length() != 4) {
            SecureRandom random = new SecureRandom();
            pin = String.format("%04d", random.nextInt(10000));
            p.edit().putString(KEY_RESCUE_PIN, pin).apply();
        }
        return pin;
    }

    public static String peekRescuePin(Context context) {
        String pin = prefs(context).getString(KEY_RESCUE_PIN, null);
        return pin != null && pin.length() == 4 ? pin : "";
    }

    public static void setRescuePin(Context context, String pin) {
        if (pin != null && pin.matches("\\d{4}")) {
            prefs(context).edit().putString(KEY_RESCUE_PIN, pin).apply();
        }
    }

    /** The receiver's rescue PIN, learned over the connection and kept for rescues. */
    public static String getRemoteRescuePin(Context context) {
        String pin = prefs(context).getString(KEY_REMOTE_PIN, null);
        return pin != null && pin.length() == 4 ? pin : "";
    }

    public static void setRemoteRescuePin(Context context, String pin) {
        if (pin != null && pin.matches("\\d{4}")) {
            prefs(context).edit().putString(KEY_REMOTE_PIN, pin).apply();
        }
    }

    public static boolean isSoundRescueEnabled(Context context) {
        // On by default: a stuck receiver can no longer be told to start listening.
        return prefs(context).getBoolean(KEY_SOUND_RESCUE, true);
    }

    public static void setSoundRescueEnabled(Context context, boolean enabled) {
        prefs(context).edit().putBoolean(KEY_SOUND_RESCUE, enabled).apply();
    }

    public static boolean isReceiverEnabled(Context context) {
        return prefs(context).getBoolean(KEY_RECEIVER_ENABLED, false);
    }

    public static void setReceiverEnabled(Context context, boolean enabled) {
        prefs(context).edit().putBoolean(KEY_RECEIVER_ENABLED, enabled).apply();
    }

    public static String getLastDevice(Context context) {
        return prefs(context).getString(KEY_LAST_DEVICE, "");
    }

    public static void setLastDevice(Context context, String address) {
        prefs(context).edit().putString(KEY_LAST_DEVICE, address == null ? "" : address).apply();
    }

    public static float getSensitivity(Context context) {
        return prefs(context).getFloat(KEY_SENSITIVITY, 1.35f);
    }

    public static void setSensitivity(Context context, float value) {
        prefs(context).edit().putFloat(KEY_SENSITIVITY, Math.max(0.4f, Math.min(3.0f, value))).apply();
    }

    /** Vertical center of the pattern dots, 0..1 of the screen height. */
    public static float getPatternCenterY(Context context) {
        return prefs(context).getFloat(KEY_PATTERN_Y, 0.70f);
    }

    public static void setPatternCenterY(Context context, float value) {
        // commit() writes synchronously so the position survives an immediate
        // update or power-off instead of staying only in memory.
        prefs(context).edit().putFloat(KEY_PATTERN_Y,
                Math.max(0.4f, Math.min(0.9f, value))).commit();
    }

    /** Saved pattern positions. Slot 1 defaults to the lock-screen position (78%). */
    public static float getPatternPresetY(Context context, int slot) {
        String key = slot == 1 ? KEY_PATTERN_PRESET_1 : KEY_PATTERN_PRESET_2;
        float fallback = slot == 1 ? 0.78f : 0.70f;
        return prefs(context).getFloat(key, fallback);
    }

    public static void setPatternPresetY(Context context, int slot, float value) {
        String key = slot == 1 ? KEY_PATTERN_PRESET_1 : KEY_PATTERN_PRESET_2;
        // Synchronous write: presets must survive the very next app update.
        // Android keeps app data across updates, so saved values are preserved;
        // the defaults in getPatternPresetY only apply on a fresh install.
        prefs(context).edit().putFloat(key,
                Math.max(0.4f, Math.min(0.9f, value))).commit();
    }

    /** Scale of the outline's pointer box: 0.5 (small) to 1.4 (large). */
    public static float getPointerBoxScale(Context context) {
        return prefs(context).getFloat(KEY_POINTER_BOX, 1.0f);
    }

    public static void setPointerBoxScale(Context context, float value) {
        prefs(context).edit().putFloat(KEY_POINTER_BOX,
                Math.max(0.5f, Math.min(1.4f, value))).apply();
    }

    public static String getUpdateUrl(Context context) {
        String stored = prefs(context).getString(KEY_UPDATE_URL, "");
        if (stored != null && !stored.trim().isEmpty()) {
            return stored.trim();
        }
        // Hardcoded default update feed; a URL saved in Updates overrides it.
        return context.getString(R.string.default_update_url).trim();
    }

    public static long getLastUpdateCheck(Context context) {
        return prefs(context).getLong(KEY_LAST_UPDATE_CHECK, 0L);
    }

    public static void setLastUpdateCheck(Context context, long timeMs) {
        prefs(context).edit().putLong(KEY_LAST_UPDATE_CHECK, timeMs).commit();
    }

    public static int getUpdateReadyVersion(Context context) {
        return prefs(context).getInt(KEY_UPDATE_READY_VC, 0);
    }

    public static void setUpdateReadyVersion(Context context, int versionCode) {
        prefs(context).edit().putInt(KEY_UPDATE_READY_VC, versionCode).commit();
    }

    public static void setUpdateUrl(Context context, String url) {
        prefs(context).edit().putString(KEY_UPDATE_URL, url == null ? "" : url.trim()).apply();
    }
}
