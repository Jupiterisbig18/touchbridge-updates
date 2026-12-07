package com.touchbridge;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageInstaller;
import android.widget.Toast;

/**
 * Receives PackageInstaller session results for in-app updates. Handles the
 * user-confirmation step (unknown-sources permission / install prompt) by
 * launching the system confirmation activity Android provides.
 */
public final class InstallReceiver extends BroadcastReceiver {
    @Override
    public void onReceive(Context context, Intent intent) {
        int status = intent.getIntExtra(PackageInstaller.EXTRA_STATUS,
                PackageInstaller.STATUS_FAILURE);
        String message = intent.getStringExtra(PackageInstaller.EXTRA_STATUS_MESSAGE);
        switch (status) {
            case PackageInstaller.STATUS_PENDING_USER_ACTION: {
                Intent confirm = intent.getParcelableExtra(Intent.EXTRA_INTENT);
                if (confirm != null) {
                    confirm.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
                    try {
                        context.startActivity(confirm);
                    } catch (Throwable ignored) {
                    }
                }
                break;
            }
            case PackageInstaller.STATUS_SUCCESS:
                Toast.makeText(context, R.string.updates_install_help, Toast.LENGTH_LONG).show();
                break;
            default:
                Toast.makeText(context,
                        message == null || message.isEmpty()
                                ? context.getString(R.string.not_available) : message,
                        Toast.LENGTH_LONG).show();
                break;
        }
    }
}
