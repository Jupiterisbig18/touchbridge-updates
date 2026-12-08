package com.touchbridge;

import android.content.ComponentName;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.net.Uri;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.provider.Settings;
import android.widget.Button;
import android.widget.Switch;
import android.widget.TextView;
import android.widget.Toast;

import java.util.ArrayList;

public class ReceiverActivity extends android.app.Activity {
    private final Handler handler = new Handler(Looper.getMainLooper());
    private TextView statusText;
    private TextView accessibilityText;
    private TextView soundStatusText;
    private TextView rescuePinText;
    private Switch soundSwitch;
    private boolean updatingSwitch;
    private boolean pendingSoundEnable;

    private final Runnable poller = new Runnable() {
        @Override
        public void run() {
            updateStatus();
            handler.postDelayed(this, 800L);
        }
    };

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        DiagLog.init(this);
        DiagLog.log(this, "RECEIVER", "receiver activity onCreate", "");
        setContentView(R.layout.activity_receiver);

        statusText = findViewById(R.id.statusText);
        accessibilityText = findViewById(R.id.accessibilityText);
        soundStatusText = findViewById(R.id.soundStatusText);
        rescuePinText = findViewById(R.id.rescuePinText);
        soundSwitch = findViewById(R.id.switchSound);

        rescuePinText.setText(getString(R.string.rescue_pin_label, Prefs.getRescuePin(this)));

        findViewById(R.id.buttonAccessibility).setOnClickListener(v -> {
            try {
                startActivity(new Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS));
                Toast.makeText(this, R.string.enable_accessibility, Toast.LENGTH_LONG).show();
            } catch (Throwable error) {
                Toast.makeText(this, R.string.not_available, Toast.LENGTH_SHORT).show();
            }
        });

        findViewById(R.id.buttonBluetooth).setOnClickListener(v -> {
            try {
                startActivity(new Intent(Settings.ACTION_BLUETOOTH_SETTINGS));
            } catch (Throwable error) {
                Toast.makeText(this, R.string.not_available, Toast.LENGTH_SHORT).show();
            }
        });

        findViewById(R.id.buttonStart).setOnClickListener(v -> startReceiver());
        findViewById(R.id.buttonStop).setOnClickListener(v -> {
            ReceiverService.stop(this);
            Toast.makeText(this, R.string.status_stopped, Toast.LENGTH_SHORT).show();
            updateStatus();
        });
        findViewById(R.id.buttonBattery).setOnClickListener(v -> showBatteryDialog());
        findViewById(R.id.buttonUpdates).setOnClickListener(v -> startActivity(
                new Intent(this, UpdateActivity.class)));
        findViewById(R.id.buttonDiagnostics).setOnClickListener(v -> DiagLog.showDialog(this));

        updatingSwitch = true;
        soundSwitch.setChecked(Prefs.isSoundRescueEnabled(this));
        updatingSwitch = false;
        soundSwitch.setOnCheckedChangeListener((buttonView, checked) -> {
            if (updatingSwitch) {
                return;
            }
            if (!checked) {
                Prefs.setSoundRescueEnabled(this, false);
                ReceiverService.sync(this);
                updateStatus();
                return;
            }
            if (!Permissions.hasMicrophone(this)) {
                pendingSoundEnable = true;
                Permissions.requestMicrophone(this);
                return;
            }
            enableSoundRescue();
        });

        requestStartupPermissions();
    }

    @Override
    protected void onResume() {
        super.onResume();
        if (Prefs.isReceiverEnabled(this)) {
            ReceiverService.sync(this);
        }
        updateStatus();
        handler.removeCallbacks(poller);
        handler.post(poller);
    }

    @Override
    protected void onPause() {
        super.onPause();
        handler.removeCallbacks(poller);
    }

    private void requestStartupPermissions() {
        ArrayList<String> missing = new ArrayList<>();
        if (!Permissions.hasBluetoothConnect(this)) {
            missing.add(android.Manifest.permission.BLUETOOTH_CONNECT);
        }
        if (!Permissions.hasNotifications(this)) {
            missing.add(android.Manifest.permission.POST_NOTIFICATIONS);
        }
        if (!missing.isEmpty()) {
            requestPermissions(missing.toArray(new String[0]),
                    Permissions.REQUEST_RECEIVER_PERMISSIONS);
        }
    }

    private void startReceiver() {
        if (!Permissions.hasBluetoothConnect(this)) {
            Permissions.requestReceiverPermissions(this);
            Toast.makeText(this, R.string.permission_bluetooth, Toast.LENGTH_LONG).show();
            return;
        }
        if (!isAccessibilityEnabled()) {
            Toast.makeText(this, R.string.accessibility_not_enabled, Toast.LENGTH_LONG).show();
        }
        ReceiverService.start(this);
        updateStatus();
    }

    private void enableSoundRescue() {
        Prefs.setSoundRescueEnabled(this, true);
        ReceiverService.sync(this);
        updateStatus();
    }

    private void updateStatus() {
        ReceiverService.Status status = ReceiverService.getStatus();
        boolean accessibility = isAccessibilityEnabled();

        if (status.connected) {
            statusText.setText(getString(R.string.status_connected,
                    status.clientName == null || status.clientName.isEmpty()
                            ? getString(R.string.unknown) : status.clientName));
            statusText.setTextColor(getColor(R.color.success));
        } else if (status.running && status.listening) {
            statusText.setText(R.string.status_waiting);
            statusText.setTextColor(getColor(R.color.accent_dark));
        } else if (status.running) {
            statusText.setText(R.string.status_starting);
            statusText.setTextColor(getColor(R.color.text_primary));
        } else {
            statusText.setText(R.string.status_stopped);
            statusText.setTextColor(getColor(R.color.text_secondary));
        }

        accessibilityText.setText(accessibility
                ? R.string.status_accessibility_on : R.string.status_accessibility_off);
        accessibilityText.setTextColor(getColor(accessibility
                ? R.color.success : R.color.warning));

        if (status.soundListening) {
            soundStatusText.setText(R.string.status_sound_listening);
            soundStatusText.setTextColor(getColor(R.color.success));
        } else if (status.soundError != null && !status.soundError.isEmpty()) {
            soundStatusText.setText(status.soundError);
            soundStatusText.setTextColor(getColor(R.color.danger));
        } else if (!status.connected && !status.error.isEmpty()) {
            soundStatusText.setText(getString(R.string.status_error, status.error));
            soundStatusText.setTextColor(getColor(R.color.warning));
        } else {
            soundStatusText.setText("");
        }

        updatingSwitch = true;
        soundSwitch.setChecked(Prefs.isSoundRescueEnabled(this));
        updatingSwitch = false;
    }

    private boolean isAccessibilityEnabled() {
        String enabled = Settings.Secure.getString(
                getContentResolver(), Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES);
        if (enabled == null || enabled.isEmpty()) {
            return false;
        }
        ComponentName component = new ComponentName(this, ReceiverAccessibilityService.class);
        String flattened = component.flattenToString();
        String shortName = component.flattenToShortString();
        for (String item : enabled.split(":")) {
            if (item.equalsIgnoreCase(flattened) || item.equalsIgnoreCase(shortName)) {
                return true;
            }
        }
        return false;
    }

    private void showBatteryDialog() {
        new android.app.AlertDialog.Builder(this)
                .setTitle(R.string.battery_settings)
                .setMessage(R.string.battery_dialog_message)
                .setPositiveButton(R.string.battery_dialog_open, (dialog, which) -> {
                    try {
                        Intent intent = new Intent(
                                Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS);
                        intent.setData(Uri.parse("package:" + getPackageName()));
                        startActivity(intent);
                    } catch (Throwable error) {
                        try {
                            startActivity(new Intent(
                                    Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS));
                        } catch (Throwable ignored) {
                            Toast.makeText(this, R.string.not_available, Toast.LENGTH_SHORT).show();
                        }
                    }
                })
                .setNeutralButton(R.string.battery_dialog_auto_start, (dialog, which) -> {
                    try {
                        Intent intent = new Intent(
                                Settings.ACTION_APPLICATION_DETAILS_SETTINGS);
                        intent.setData(Uri.parse("package:" + getPackageName()));
                        startActivity(intent);
                    } catch (Throwable error) {
                        Toast.makeText(this, R.string.not_available, Toast.LENGTH_SHORT).show();
                    }
                })
                .setNegativeButton(R.string.close, null)
                .show();
    }

    @Override
    public void onRequestPermissionsResult(int requestCode, String[] permissions,
                                           int[] grantResults) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults);
        if (requestCode == Permissions.REQUEST_MICROPHONE) {
            boolean granted = grantResults.length > 0
                    && grantResults[0] == PackageManager.PERMISSION_GRANTED;
            if (granted && pendingSoundEnable) {
                pendingSoundEnable = false;
                enableSoundRescue();
            } else {
                pendingSoundEnable = false;
                updatingSwitch = true;
                soundSwitch.setChecked(false);
                updatingSwitch = false;
                Prefs.setSoundRescueEnabled(this, false);
                Toast.makeText(this, R.string.permission_microphone, Toast.LENGTH_LONG).show();
            }
        }
        updateStatus();
    }
}
