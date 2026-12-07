package com.touchbridge;

import android.Manifest;
import android.app.Activity;
import android.content.Context;
import android.content.pm.PackageManager;
import android.os.Build;

public final class Permissions {
    public static final int REQUEST_RECEIVER_PERMISSIONS = 1001;
    public static final int REQUEST_CONTROLLER_PERMISSIONS = 1002;
    public static final int REQUEST_MICROPHONE = 1003;

    private Permissions() {
    }

    public static boolean hasBluetoothConnect(Context context) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            return context.checkSelfPermission(Manifest.permission.BLUETOOTH_CONNECT)
                    == PackageManager.PERMISSION_GRANTED;
        }
        return true;
    }

    public static boolean hasNotifications(Context context) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            return context.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS)
                    == PackageManager.PERMISSION_GRANTED;
        }
        return true;
    }

    public static boolean hasMicrophone(Context context) {
        return context.checkSelfPermission(Manifest.permission.RECORD_AUDIO)
                == PackageManager.PERMISSION_GRANTED;
    }

    public static void requestReceiverPermissions(Activity activity) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            activity.requestPermissions(new String[]{
                    Manifest.permission.BLUETOOTH_CONNECT,
                    Manifest.permission.POST_NOTIFICATIONS
            }, REQUEST_RECEIVER_PERMISSIONS);
        } else if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            activity.requestPermissions(new String[]{
                    Manifest.permission.BLUETOOTH_CONNECT
            }, REQUEST_RECEIVER_PERMISSIONS);
        }
    }

    public static void requestControllerPermissions(Activity activity) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            activity.requestPermissions(new String[]{
                    Manifest.permission.BLUETOOTH_CONNECT
            }, REQUEST_CONTROLLER_PERMISSIONS);
        }
    }

    public static void requestMicrophone(Activity activity) {
        activity.requestPermissions(new String[]{
                Manifest.permission.RECORD_AUDIO
        }, REQUEST_MICROPHONE);
    }
}
