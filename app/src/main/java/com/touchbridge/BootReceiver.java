package com.touchbridge;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;

public class BootReceiver extends BroadcastReceiver {
    @Override
    public void onReceive(Context context, Intent intent) {
        if (intent == null || intent.getAction() == null) {
            return;
        }
        DiagLog.init(context);
        String action = intent.getAction();
        DiagLog.log(context, "RECEIVER", "BootReceiver " + action,
                "receiverEnabled=" + Prefs.isReceiverEnabled(context));
        boolean shouldStart = Intent.ACTION_BOOT_COMPLETED.equals(action)
                || Intent.ACTION_LOCKED_BOOT_COMPLETED.equals(action)
                || Intent.ACTION_MY_PACKAGE_REPLACED.equals(action)
                || Intent.ACTION_POWER_CONNECTED.equals(action)
                || "android.intent.action.QUICKBOOT_POWERON".equals(action)
                || "com.htc.intent.action.QUICKBOOT_POWERON".equals(action);
        if (shouldStart && Prefs.isReceiverEnabled(context)) {
            ReceiverService.start(context);
        }
    }
}
