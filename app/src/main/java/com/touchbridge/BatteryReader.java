package com.touchbridge;

import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.os.BatteryManager;

public final class BatteryReader {
    public static final class Info {
        public int percent = -1;
        /** BatteryManager EXTRA_PLUGGED bitmask (AC/USB/wireless...), 0 if unknown. */
        public int plugged = 0;
        public int voltageMv = 0;
        /** Cumulative energy counter in nWh, or Long.MIN_VALUE when unsupported. */
        public long energyNwh = Long.MIN_VALUE;

        public boolean isChargingOrPlugged() {
            return plugged != 0;
        }
    }

    private BatteryReader() {
    }

    public static Info read(Context context) {
        Info info = new Info();
        try {
            BatteryManager manager = context.getSystemService(BatteryManager.class);
            if (manager != null) {
                info.percent = manager.getIntProperty(BatteryManager.BATTERY_PROPERTY_CAPACITY);
                info.energyNwh = manager.getLongProperty(BatteryManager.BATTERY_PROPERTY_ENERGY_COUNTER);
            }
        } catch (Throwable ignored) {
        }
        try {
            Intent sticky = context.registerReceiver(null,
                    new IntentFilter(Intent.ACTION_BATTERY_CHANGED));
            if (sticky != null) {
                info.voltageMv = sticky.getIntExtra(BatteryManager.EXTRA_VOLTAGE, 0);
                info.plugged = sticky.getIntExtra(BatteryManager.EXTRA_PLUGGED, 0);
                if (info.percent < 0 || info.percent > 100) {
                    int level = sticky.getIntExtra(BatteryManager.EXTRA_LEVEL, -1);
                    int scale = sticky.getIntExtra(BatteryManager.EXTRA_SCALE, 0);
                    if (level >= 0 && scale > 0) {
                        info.percent = Math.round(level * 100f / scale);
                    }
                }
            }
        } catch (Throwable ignored) {
        }
        return info;
    }
}
