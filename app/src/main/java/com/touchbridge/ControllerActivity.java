package com.touchbridge;

import android.bluetooth.BluetoothAdapter;
import android.bluetooth.BluetoothDevice;
import android.content.Intent;
import android.graphics.Color;
import android.os.Bundle;
import android.provider.Settings;
import android.text.InputFilter;
import android.text.InputType;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.ArrayAdapter;
import android.widget.Button;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.SeekBar;
import android.widget.Spinner;
import android.widget.TextView;
import android.widget.Toast;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Set;

public class ControllerActivity extends android.app.Activity {
    private BluetoothAdapter adapter;
    private final List<BluetoothDevice> devices = new ArrayList<>();
    private ArrayAdapter<String> deviceAdapter;
    private Spinner deviceSpinner;
    private TextView statusText;
    private TextView batteryText;
    private TextView outlineBatteryText;
    private View controllerHeader;
    private View connectCard;
    private View modeRow;
    private View outlineNavBar;
    private View bottomNavRow;
    private View bottomActionRow;
    private Button fullscreenButton;
    private android.view.View controllerRoot;
    private int rootPaddingLeft;
    private int rootPaddingTop;
    private int rootPaddingRight;
    private int rootPaddingBottom;
    private boolean outlineFullscreen;
    private long connectedAtElapsedMs;
    private int batteryBaselinePercent = -1;
    private long batteryBaselineEnergy = Long.MIN_VALUE;
    private int batteryPercent = -1;
    private int batteryPlugged;
    private int batteryVoltageMv;
    private long batteryEnergy = Long.MIN_VALUE;
    private final Runnable batteryTicker = new Runnable() {
        @Override
        public void run() {
            updateBatteryLabel();
            mainHandler.postDelayed(this, 15000L);
        }
    };
    private Button connectButton;
    private TouchpadView touchpad;
    private DeviceOutlineView outlineView;
    private TextView hintText;
    private View patternPresetRow;
    private Button patternPreset1;
    private Button patternPreset2;
    private static final int MODE_TOUCHPAD = 0;
    private static final int MODE_OUTLINE = 1;
    private static final int MODE_PATTERN = 2;
    private int mode = MODE_OUTLINE;
    private BluetoothClient client;
    private int connectionToken;
    private final android.os.Handler mainHandler = new android.os.Handler(android.os.Looper.getMainLooper());
    private final Runnable reconnectRunnable = this::autoReconnect;
    private boolean userDisconnected;
    private int reconnectAttempts;

    private android.content.BroadcastReceiver systemReceiver;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        DiagLog.init(this);
        DiagLog.log(this, "CONTROLLER", "controller activity onCreate", "");
        registerSystemReceiver();
        setContentView(R.layout.activity_controller);
        getWindow().addFlags(android.view.WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);

        deviceSpinner = findViewById(R.id.deviceSpinner);
        statusText = findViewById(R.id.controllerStatus);
        batteryText = findViewById(R.id.controllerBattery);
        outlineBatteryText = findViewById(R.id.outlineBattery);
        controllerHeader = findViewById(R.id.controllerHeader);
        connectCard = findViewById(R.id.connectCard);
        modeRow = findViewById(R.id.modeRow);
        outlineNavBar = findViewById(R.id.outlineNavBar);
        bottomNavRow = findViewById(R.id.bottomNavRow);
        bottomActionRow = findViewById(R.id.bottomActionRow);
        fullscreenButton = findViewById(R.id.buttonFullscreenOutline);
        controllerRoot = findViewById(R.id.controllerRoot);
        if (controllerRoot != null) {
            rootPaddingLeft = controllerRoot.getPaddingLeft();
            rootPaddingTop = controllerRoot.getPaddingTop();
            rootPaddingRight = controllerRoot.getPaddingRight();
            rootPaddingBottom = controllerRoot.getPaddingBottom();
        }
        connectButton = findViewById(R.id.buttonConnect);
        touchpad = findViewById(R.id.touchpad);
        outlineView = findViewById(R.id.outlineView);
        outlineView.setPointerBoxScale(Prefs.getPointerBoxScale(this));
        outlineView.setPatternCenterY(Prefs.getPatternCenterY(this));
        hintText = findViewById(R.id.controllerHint);
        patternPresetRow = findViewById(R.id.patternPresetRow);
        patternPreset1 = findViewById(R.id.buttonPatternPreset1);
        patternPreset2 = findViewById(R.id.buttonPatternPreset2);
        setupPatternPreset(patternPreset1, 1);
        setupPatternPreset(patternPreset2, 2);
        updatePatternPresetLabels();
        findViewById(R.id.buttonModeToggle).setOnClickListener(
                v -> setMode((mode + 1) % 3));
        fullscreenButton.setOnClickListener(v -> setOutlineFullscreen(true));
        findViewById(R.id.buttonOutlineBack).setOnClickListener(
                v -> sendKey(Protocol.KEY_BACK));
        findViewById(R.id.buttonOutlineHome).setOnClickListener(
                v -> sendKey(Protocol.KEY_HOME));
        findViewById(R.id.buttonOutlineRecents).setOnClickListener(
                v -> sendKey(Protocol.KEY_RECENTS));
        findViewById(R.id.buttonOutlineExitFullscreen).setOnClickListener(
                v -> setOutlineFullscreen(false));
        setMode(mode);
        outlineView.setListener(new DeviceOutlineView.Listener() {
            @Override
            public void onGesture(float[] xs, float[] ys, int[] ts) {
                if (client != null) {
                    client.sendGesture(xs, ys, ts);
                }
            }

            @Override
            public void onPointerMove(float dx, float dy) {
                if (client != null) {
                    client.sendMove(dx, dy);
                }
            }

            @Override
            public void onPointerSet(float x, float y) {
                if (client != null) {
                    client.sendMoveAbs(x, y);
                }
            }

            @Override
            public void onClick() {
                if (client != null) {
                    client.sendClick();
                }
            }

            @Override
            public void onPattern(int[] pattern) {
                if (client != null && client.isConnected()) {
                    sendPattern(pattern);
                }
            }
        });

        deviceAdapter = new ArrayAdapter<>(this,
                android.R.layout.simple_spinner_item, new ArrayList<>());
        deviceAdapter.setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item);
        deviceSpinner.setAdapter(deviceAdapter);

        adapter = BluetoothAdapter.getDefaultAdapter();

        connectButton.setOnClickListener(v -> {
            if (client != null && client.isConnected()) {
                disconnect();
            } else {
                connectSelected();
            }
        });

        touchpad.setListener(new TouchpadView.Listener() {
            @Override
            public void onMove(float normalizedDx, float normalizedDy) {
                if (client != null) {
                    float s = Prefs.getSensitivity(ControllerActivity.this);
                    client.sendMove(normalizedDx * s, normalizedDy * s);
                }
            }

            @Override
            public void onClick() {
                if (client != null) {
                    client.sendClick();
                }
            }

            @Override
            public void onLongPress() {
                if (client != null) {
                    client.sendLongPress();
                }
            }

            @Override
            public void onScroll(float normalizedDy) {
                if (client != null) {
                    client.sendScroll(normalizedDy);
                }
            }

            @Override
            public void onDrag(float[] dxs, float[] dys, int[] ts) {
                if (client != null) {
                    client.sendDrag(dxs, dys, ts);
                }
            }
        });

        findViewById(R.id.buttonBack).setOnClickListener(v -> sendKey(Protocol.KEY_BACK));
        findViewById(R.id.buttonHome).setOnClickListener(v -> sendKey(Protocol.KEY_HOME));
        findViewById(R.id.buttonRecents).setOnClickListener(v -> sendKey(Protocol.KEY_RECENTS));
        findViewById(R.id.buttonNotifications).setOnClickListener(v -> {
            sendKey(Protocol.KEY_NOTIFICATIONS);
            if (client != null) {
                client.sendWake();
            }
        });
        findViewById(R.id.buttonWake).setOnClickListener(v -> {
            if (client != null && client.isConnected()) {
                client.sendWake();
            } else {
                Toast.makeText(this, R.string.controller_status_disconnected,
                        Toast.LENGTH_SHORT).show();
            }
        });
        findViewById(R.id.buttonSoundRescue).setOnClickListener(v -> showSoundRescueDialog());
        findViewById(R.id.buttonSettings).setOnClickListener(v -> showSettingsMenu());

        if (!Permissions.hasBluetoothConnect(this)) {
            Permissions.requestControllerPermissions(this);
        } else {
            loadDevices();
        }
        if (adapter == null) {
            statusText.setText(R.string.bluetooth_unavailable);
        } else if (!adapter.isEnabled()) {
            statusText.setText(R.string.bluetooth_disabled);
        }
    }

    private void registerSystemReceiver() {
        try {
            android.content.IntentFilter filter = new android.content.IntentFilter();
            filter.addAction(android.bluetooth.BluetoothAdapter.ACTION_STATE_CHANGED);
            filter.addAction(android.bluetooth.BluetoothDevice.ACTION_ACL_CONNECTED);
            filter.addAction(android.bluetooth.BluetoothDevice.ACTION_ACL_DISCONNECTED);
            filter.addAction(Intent.ACTION_SCREEN_OFF);
            filter.addAction(Intent.ACTION_SCREEN_ON);
            systemReceiver = new android.content.BroadcastReceiver() {
                @Override
                public void onReceive(android.content.Context context, Intent intent) {
                    if (intent == null || intent.getAction() == null) {
                        return;
                    }
                    String detail = "";
                    if (android.bluetooth.BluetoothAdapter.ACTION_STATE_CHANGED.equals(intent.getAction())) {
                        int state = intent.getIntExtra(android.bluetooth.BluetoothAdapter.EXTRA_STATE, -1);
                        int prev = intent.getIntExtra(android.bluetooth.BluetoothAdapter.EXTRA_PREVIOUS_STATE, -1);
                        detail = "btState " + prev + "->" + state
                                + " (10=off 11=turning_on 12=on 13=turning_off)"
                                + " linkConnected=" + (client != null && client.isConnected());
                    } else if (intent.getAction().contains("ACL")) {
                        detail = String.valueOf(intent.getParcelableExtra(
                                android.bluetooth.BluetoothDevice.EXTRA_DEVICE))
                                + " linkConnected=" + (client != null && client.isConnected());
                    }
                    DiagLog.log(context, "CONTROLLER", "broadcast " + intent.getAction(), detail);
                }
            };
            registerReceiver(systemReceiver, filter, android.content.Context.RECEIVER_NOT_EXPORTED);
        } catch (Throwable ignored) {
        }
    }

    private void unregisterSystemReceiver() {
        try {
            if (systemReceiver != null) {
                unregisterReceiver(systemReceiver);
                systemReceiver = null;
            }
        } catch (Throwable ignored) {
        }
    }

    @Override
    protected void onResume() {
        super.onResume();
        DiagLog.log(this, "CONTROLLER", "controller onResume",
                "linkConnected=" + (client != null && client.isConnected()));
        if (Permissions.hasBluetoothConnect(this)) {
            loadDevices();
        }
    }

    @Override
    protected void onDestroy() {
        DiagLog.log(this, "CONTROLLER", "controller onDestroy",
                "linkConnected=" + (client != null && client.isConnected())
                        + " finishing=" + isFinishing());
        unregisterSystemReceiver();
        userDisconnected = true;
        cancelReconnect();
        mainHandler.removeCallbacksAndMessages(null);
        connectionToken++;
        if (client != null) {
            client.close();
            client = null;
        }
        super.onDestroy();
    }

    @Override
    public void onRequestPermissionsResult(int requestCode, String[] permissions,
                                           int[] grantResults) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults);
        if (requestCode == Permissions.REQUEST_CONTROLLER_PERMISSIONS) {
            if (Permissions.hasBluetoothConnect(this)) {
                loadDevices();
            } else {
                statusText.setText(R.string.permission_bluetooth);
            }
        }
    }

    private void loadDevices() {
        if (adapter == null) {
            statusText.setText(R.string.bluetooth_unavailable);
            return;
        }
        try {
            Set<BluetoothDevice> bonded = adapter.getBondedDevices();
            devices.clear();
            if (bonded != null) {
                devices.addAll(bonded);
            }
        } catch (SecurityException error) {
            statusText.setText(R.string.permission_bluetooth);
            return;
        }
        Collections.sort(devices, (left, right) -> safeName(left).compareToIgnoreCase(safeName(right)));

        List<String> labels = new ArrayList<>();
        for (BluetoothDevice device : devices) {
            labels.add(safeName(device));
        }
        String previous = deviceSpinner.getSelectedItem() instanceof String
                ? (String) deviceSpinner.getSelectedItem() : "";
        String lastAddress = Prefs.getLastDevice(this);
        int restoreIndex = -1;

        deviceAdapter.clear();
        deviceAdapter.addAll(labels);
        deviceAdapter.notifyDataSetChanged();

        for (int i = 0; i < devices.size(); i++) {
            String address = devices.get(i).getAddress();
            if (address != null && address.equals(lastAddress)) {
                restoreIndex = i;
            } else if (restoreIndex < 0 && labels.get(i).equals(previous)) {
                restoreIndex = i;
            }
        }
        if (restoreIndex >= 0 && restoreIndex < deviceAdapter.getCount()) {
            deviceSpinner.setSelection(restoreIndex);
        }
        if (devices.isEmpty()) {
            statusText.setText(R.string.controller_no_devices);
        }
    }

    private String safeName(BluetoothDevice device) {
        try {
            String name = device.getName();
            if (name != null && !name.isEmpty()) {
                return name;
            }
            String address = device.getAddress();
            return address == null ? getString(R.string.unknown) : address;
        } catch (SecurityException error) {
            return getString(R.string.unknown);
        }
    }

    private void connectSelected() {
        connectSelected(false);
    }

    private void connectSelected(boolean automatic) {
        cancelReconnect();
        userDisconnected = false;
        if (adapter == null) {
            if (!automatic) {
                Toast.makeText(this, R.string.bluetooth_unavailable, Toast.LENGTH_LONG).show();
            }
            return;
        }
        try {
            if (!adapter.isEnabled()) {
                if (!automatic) {
                    Toast.makeText(this, R.string.bluetooth_disabled, Toast.LENGTH_LONG).show();
                    startActivity(new Intent(Settings.ACTION_BLUETOOTH_SETTINGS));
                } else {
                    scheduleReconnect();
                }
                return;
            }
        } catch (SecurityException error) {
            if (!automatic) {
                Permissions.requestControllerPermissions(this);
            }
            return;
        }

        if (devices.isEmpty()) {
            loadDevices();
        }
        if (devices.isEmpty()) {
            if (!automatic) {
                Toast.makeText(this, R.string.controller_no_devices, Toast.LENGTH_LONG).show();
                try {
                    startActivity(new Intent(Settings.ACTION_BLUETOOTH_SETTINGS));
                } catch (Throwable ignored) {
                }
            } else {
                scheduleReconnect();
            }
            return;
        }
        int index = deviceSpinner.getSelectedItemPosition();
        if (index < 0 || index >= devices.size()) {
            index = 0;
        }
        BluetoothDevice device = devices.get(index);
        Prefs.setLastDevice(this, device.getAddress());

        if (client != null) {
            client.close();
        }
        final int token = ++connectionToken;
        statusText.setText(automatic ? R.string.controller_status_reconnecting
                : R.string.controller_status_connecting);
        statusText.setTextColor(getColor(R.color.text_secondary));
        connectButton.setEnabled(true);
        touchpad.setConnected(false);

        client = new BluetoothClient(this, device, new BluetoothClient.Listener() {
            @Override
            public void onConnected(String deviceName) {
                runOnUiThread(() -> {
                    if (token != connectionToken) {
                        return;
                    }
                    reconnectAttempts = 0;
                    connectedAtElapsedMs = android.os.SystemClock.elapsedRealtime();
                    batteryBaselinePercent = -1;
                    batteryBaselineEnergy = Long.MIN_VALUE;
                    batteryPercent = -1;
                    batteryEnergy = Long.MIN_VALUE;
                    batteryPlugged = 0;
                    batteryVoltageMv = 0;
                    batteryText.setVisibility(View.VISIBLE);
                    batteryText.setText(R.string.controller_battery_waiting);
                    outlineBatteryText.setVisibility(View.VISIBLE);
                    outlineBatteryText.setText(R.string.controller_battery_waiting);
                    mainHandler.removeCallbacks(batteryTicker);
                    mainHandler.postDelayed(batteryTicker, 15000L);
                    statusText.setText(getString(R.string.controller_status_connected, deviceName));
                    statusText.setTextColor(getColor(R.color.success));
                    connectButton.setText(R.string.controller_disconnect);
                    connectButton.setEnabled(true);
                    touchpad.setConnected(true);
                    outlineView.setConnected(true);
                });
            }

            @Override
            public void onWelcome(int protocolVersion, int screenWidth, int screenHeight,
                                  String deviceName) {
                runOnUiThread(() -> {
                    if (token != connectionToken) {
                        return;
                    }
                    if (screenWidth > 0 && screenHeight > 0) {
                        outlineView.setAspect((float) screenWidth / screenHeight);
                    }
                    if (protocolVersion != Protocol.VERSION) {
                        statusText.setText(getString(R.string.controller_status_error,
                                "Protocol mismatch"));
                        statusText.setTextColor(getColor(R.color.warning));
                    }
                    if (client != null) {
                        client.sendWake();
                    }
                });
            }

            @Override
            public void onDisconnected(String reason) {
                runOnUiThread(() -> {
                    if (token != connectionToken) {
                        return;
                    }
                    resetConnection(reason, !userDisconnected);
                });
            }

            @Override
            public void onError(String message) {
                runOnUiThread(() -> {
                    if (token != connectionToken) {
                        return;
                    }
                    resetConnection(message, !userDisconnected);
                });
            }

            @Override
            public void onCursor(float x, float y) {
                runOnUiThread(() -> {
                    if (token == connectionToken) {
                        outlineView.setCursor(x, y);
                    }
                });
            }

            @Override
            public void onRescuePin(String pin) {
                Prefs.setRemoteRescuePin(ControllerActivity.this, pin);
            }

            @Override
            public void onBattery(int percent, int plugged, int voltageMv, long energyNwh) {
                runOnUiThread(() -> {
                    if (token != connectionToken) {
                        return;
                    }
                    batteryPercent = percent;
                    batteryPlugged = plugged;
                    batteryVoltageMv = voltageMv;
                    batteryEnergy = energyNwh;
                    if (batteryBaselinePercent < 0) {
                        batteryBaselinePercent = percent;
                        batteryBaselineEnergy = energyNwh;
                    }
                    updateBatteryLabel();
                });
            }
        });
        client.connect();
    }

    private void setMode(int newMode) {
        if (newMode == MODE_TOUCHPAD && outlineFullscreen) {
            setOutlineFullscreen(false);
        }
        mode = newMode;
        Button toggle = findViewById(R.id.buttonModeToggle);
        touchpad.setVisibility(mode == MODE_TOUCHPAD ? ViewGroup.VISIBLE : ViewGroup.GONE);
        outlineView.setVisibility(mode == MODE_TOUCHPAD ? ViewGroup.GONE : ViewGroup.VISIBLE);
        outlineView.setPatternMode(mode == MODE_PATTERN);
        patternPresetRow.setVisibility(mode == MODE_PATTERN && !outlineFullscreen
                ? ViewGroup.VISIBLE : ViewGroup.GONE);
        fullscreenButton.setVisibility(mode == MODE_TOUCHPAD ? ViewGroup.GONE : ViewGroup.VISIBLE);
        if (mode == MODE_TOUCHPAD) {
            toggle.setText(R.string.controller_touchpad_mode);
            hintText.setText(R.string.controller_hint);
        } else if (mode == MODE_OUTLINE) {
            toggle.setText(R.string.controller_outline_mode);
            hintText.setText(R.string.controller_outline_hint);
        } else {
            toggle.setText(R.string.controller_pattern_mode);
            hintText.setText(R.string.controller_pattern_hint);
        }
    }

    private void setupPatternPreset(Button button, int slot) {
        button.setOnClickListener(v -> applyPatternPreset(slot));
        button.setOnLongClickListener(v -> {
            showPatternPresetEditDialog(slot);
            return true;
        });
    }

    private void showPatternPresetEditDialog(int slot) {
        float current = Prefs.getPatternPresetY(this, slot);
        LinearLayout content = new LinearLayout(this);
        content.setOrientation(LinearLayout.VERTICAL);
        int padding = Math.round(20f * getResources().getDisplayMetrics().density);
        content.setPadding(padding, padding / 2, padding, 0);

        TextView message = new TextView(this);
        message.setText(getString(R.string.controller_preset_edit_message, slot));
        message.setTextColor(getColor(R.color.text_secondary));
        message.setTextSize(14f);
        content.addView(message);

        final SeekBar seekBar = new SeekBar(this);
        seekBar.setMax(50);
        seekBar.setProgress(Math.round((current - 0.4f) * 100f));
        content.addView(seekBar);

        TextView value = new TextView(this);
        value.setText(String.format(java.util.Locale.US, "%.0f%%", current * 100f));
        value.setTextColor(getColor(R.color.accent_dark));
        value.setTextSize(16f);
        value.setGravity(Gravity.CENTER);
        content.addView(value);
        seekBar.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            @Override
            public void onProgressChanged(SeekBar bar, int progress, boolean fromUser) {
                float y = 0.4f + progress / 100f;
                value.setText(String.format(java.util.Locale.US, "%.0f%%", y * 100f));
                outlineView.setPatternCenterY(y);
            }

            @Override
            public void onStartTrackingTouch(SeekBar bar) {
            }

            @Override
            public void onStopTrackingTouch(SeekBar bar) {
            }
        });

        new android.app.AlertDialog.Builder(this)
                .setTitle(getString(R.string.controller_preset_edit_title, slot))
                .setView(content)
                .setPositiveButton(R.string.controller_save, (dialog, which) -> {
                    float y = 0.4f + seekBar.getProgress() / 100f;
                    Prefs.setPatternPresetY(this, slot, y);
                    Prefs.setPatternCenterY(this, y);
                    outlineView.setPatternCenterY(y);
                    updatePatternPresetLabels();
                    Toast.makeText(this, getString(R.string.controller_preset_saved, slot),
                            Toast.LENGTH_SHORT).show();
                })
                .setNegativeButton(R.string.cancel, (dialog, which) ->
                        outlineView.setPatternCenterY(Prefs.getPatternCenterY(this)))
                .show();
    }

    private void applyPatternPreset(int slot) {
        float y = Prefs.getPatternPresetY(this, slot);
        Prefs.setPatternCenterY(this, y);
        outlineView.setPatternCenterY(y);
    }

    private void updatePatternPresetLabels() {
        patternPreset1.setText(String.format(java.util.Locale.US, "Preset 1 · %.0f%%",
                Prefs.getPatternPresetY(this, 1) * 100f));
        patternPreset2.setText(String.format(java.util.Locale.US, "Preset 2 · %.0f%%",
                Prefs.getPatternPresetY(this, 2) * 100f));
    }

    private void setOutlineFullscreen(boolean enabled) {
        if (enabled && mode == MODE_TOUCHPAD) {
            return;
        }
        outlineFullscreen = enabled;
        outlineView.setFullScreen(enabled);
        outlineNavBar.setVisibility(enabled ? ViewGroup.VISIBLE : ViewGroup.GONE);
        int chrome = enabled ? ViewGroup.GONE : ViewGroup.VISIBLE;
        controllerHeader.setVisibility(chrome);
        connectCard.setVisibility(chrome);
        modeRow.setVisibility(chrome);
        bottomNavRow.setVisibility(chrome);
        bottomActionRow.setVisibility(chrome);
        patternPresetRow.setVisibility(enabled ? ViewGroup.GONE
                : (mode == MODE_PATTERN ? ViewGroup.VISIBLE : ViewGroup.GONE));
        if (controllerRoot != null) {
            if (enabled) {
                controllerRoot.setPadding(0, 0, 0, 0);
            } else {
                controllerRoot.setPadding(rootPaddingLeft, rootPaddingTop,
                        rootPaddingRight, rootPaddingBottom);
            }
        }
        View frame = findViewById(R.id.outlineFrame);
        if (frame != null) {
            frame.setLayoutParams(new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));
        }
        if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.R) {
            android.view.WindowInsetsController controller = getWindow().getInsetsController();
            if (controller != null) {
                if (enabled) {
                    controller.hide(android.view.WindowInsets.Type.statusBars()
                            | android.view.WindowInsets.Type.navigationBars());
                    controller.setSystemBarsBehavior(
                            android.view.WindowInsetsController.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE);
                } else {
                    controller.show(android.view.WindowInsets.Type.statusBars()
                            | android.view.WindowInsets.Type.navigationBars());
                }
            }
        }
        updateBatteryLabel();
    }

    @Override
    public void onBackPressed() {
        if (outlineFullscreen) {
            setOutlineFullscreen(false);
            return;
        }
        super.onBackPressed();
    }

    private void resetBatteryTracking() {
        mainHandler.removeCallbacks(batteryTicker);
        connectedAtElapsedMs = 0L;
        batteryBaselinePercent = -1;
        batteryBaselineEnergy = Long.MIN_VALUE;
        batteryPercent = -1;
        batteryEnergy = Long.MIN_VALUE;
        batteryPlugged = 0;
        batteryVoltageMv = 0;
        batteryText.setVisibility(View.GONE);
        outlineBatteryText.setVisibility(View.GONE);
    }

    private void updateBatteryLabel() {
        if (connectedAtElapsedMs <= 0L) {
            return;
        }
        String label;
        if (batteryPercent < 0 || batteryPercent > 100 || batteryBaselinePercent < 0) {
            label = getString(R.string.controller_battery_waiting);
        } else {
            String duration = formatDuration(
                    android.os.SystemClock.elapsedRealtime() - connectedAtElapsedMs);
            int used = batteryBaselinePercent - batteryPercent;
            String delta = used >= 0
                    ? getString(R.string.controller_battery_used, used, duration)
                    : getString(R.string.controller_battery_gained, -used, duration);
            label = getString(R.string.controller_battery_receiver, batteryPercent)
                    + " · " + delta;
            if (batteryPlugged != 0) {
                label += " · " + getString(R.string.controller_battery_charging);
            } else if (batteryBaselineEnergy != Long.MIN_VALUE
                    && batteryEnergy != Long.MIN_VALUE
                    && batteryEnergy > batteryBaselineEnergy
                    && batteryVoltageMv > 0) {
                double mah = (batteryEnergy - batteryBaselineEnergy) / 1_000_000.0
                        / (batteryVoltageMv / 1000.0);
                if (mah >= 1.0 && mah < 100000.0) {
                    label += " · " + getString(R.string.controller_battery_mah, Math.round(mah));
                }
            }
        }
        batteryText.setText(label);
        outlineBatteryText.setText(label);
    }

    private static String formatDuration(long elapsedMs) {
        long totalMinutes = Math.max(0L, elapsedMs / 60000L);
        long hours = totalMinutes / 60L;
        long minutes = totalMinutes % 60L;
        if (hours > 0) {
            return String.format(java.util.Locale.US, "%dh %02dm", hours, minutes);
        }
        return String.format(java.util.Locale.US, "%dm", minutes);
    }

    private void resetConnection(String message) {
        resetConnection(message, false);
    }

    private void resetConnection(String message, boolean allowReconnect) {
        resetBatteryTracking();
        touchpad.setConnected(false);
        outlineView.setConnected(false);
        connectButton.setText(R.string.controller_connect);
        connectButton.setEnabled(true);
        statusText.setText(message == null || message.isEmpty()
                ? getString(R.string.controller_status_disconnected)
                : getString(R.string.controller_status_error, message));
        statusText.setTextColor(getColor(R.color.danger));
        BluetoothClient old = client;
        client = null;
        if (old != null) {
            old.close();
        }
        if (allowReconnect && !userDisconnected) {
            scheduleReconnect();
        }
    }

    private void disconnect() {
        userDisconnected = true;
        resetBatteryTracking();
        cancelReconnect();
        connectionToken++;
        if (client != null) {
            client.close();
            client = null;
        }
        touchpad.setConnected(false);
        outlineView.setConnected(false);
        connectButton.setText(R.string.controller_connect);
        connectButton.setEnabled(true);
        statusText.setText(R.string.controller_status_disconnected);
        statusText.setTextColor(getColor(R.color.text_secondary));
    }

    private void scheduleReconnect() {
        if (userDisconnected || isFinishing() || isDestroyed()) {
            return;
        }
        mainHandler.removeCallbacks(reconnectRunnable);
        long delayMs = Math.min(15000L, 2000L * (1L << Math.min(reconnectAttempts, 3)));
        reconnectAttempts++;
        statusText.setText(getString(R.string.controller_status_reconnecting_in, delayMs / 1000L));
        statusText.setTextColor(getColor(R.color.text_secondary));
        mainHandler.postDelayed(reconnectRunnable, delayMs);
    }

    private void autoReconnect() {
        if (userDisconnected || isFinishing() || isDestroyed()) {
            return;
        }
        if (client != null && client.isConnected()) {
            return;
        }
        if (adapter != null) {
            try {
                if (!adapter.isEnabled()) {
                    scheduleReconnect();
                    return;
                }
            } catch (SecurityException ignored) {
            }
        }
        connectSelected(true);
    }

    private void cancelReconnect() {
        mainHandler.removeCallbacks(reconnectRunnable);
        reconnectAttempts = 0;
    }

    private void sendKey(byte key) {
        if (client == null || !client.isConnected()) {
            Toast.makeText(this, R.string.controller_status_disconnected, Toast.LENGTH_SHORT).show();
            return;
        }
        client.sendKey(key);
    }

    private void showSoundRescueDialog() {
        String savedPin = Prefs.getRemoteRescuePin(this);
        if (savedPin.isEmpty()) {
            savedPin = Prefs.peekRescuePin(this);
        }

        LinearLayout content = new LinearLayout(this);
        content.setOrientation(LinearLayout.VERTICAL);
        int padding = Math.round(20f * getResources().getDisplayMetrics().density);
        content.setPadding(padding, padding / 2, padding, 0);

        TextView message = new TextView(this);
        message.setText(R.string.controller_sound_rescue_message);
        message.setTextSize(14f);
        message.setTextColor(getColor(R.color.text_secondary));
        content.addView(message);

        TextView pinTitle = new TextView(this);
        pinTitle.setText(R.string.controller_pin_message);
        pinTitle.setTextSize(13f);
        pinTitle.setTextColor(getColor(R.color.text_primary));
        LinearLayout.LayoutParams titleParams = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        titleParams.topMargin = padding / 2;
        content.addView(pinTitle, titleParams);

        EditText pinInput = new EditText(this);
        pinInput.setText(savedPin);
        pinInput.setInputType(InputType.TYPE_CLASS_NUMBER);
        pinInput.setFilters(new InputFilter[]{new InputFilter.LengthFilter(4)});
        pinInput.setGravity(Gravity.CENTER);
        pinInput.setTextSize(22f);
        pinInput.setLetterSpacing(0.35f);
        content.addView(pinInput);

        android.app.AlertDialog dialog = new android.app.AlertDialog.Builder(this)
                .setTitle(R.string.controller_sound_rescue_title)
                .setView(content)
                .setPositiveButton(R.string.controller_play_tone, null)
                .setNegativeButton(R.string.controller_cancel, null)
                .create();
        dialog.show();
        dialog.getButton(android.app.AlertDialog.BUTTON_POSITIVE).setOnClickListener(v -> {
            String pin = pinInput.getText().toString().trim();
            if (!pin.matches("\\d{4}")) {
                Toast.makeText(this, R.string.controller_pin_message, Toast.LENGTH_SHORT).show();
                return;
            }
            Prefs.setRescuePin(this, pin);
            dialog.dismiss();
            playRescueTone(pin);
        });
    }

    private void playRescueTone(String pin) {
        String sequence = "*#" + pin + "#";
        Toast.makeText(this, R.string.controller_playing_tone, Toast.LENGTH_LONG).show();
        DtmfPlayer.play(sequence, () -> runOnUiThread(() -> {
            if (!isFinishing()) {
                Toast.makeText(this, R.string.controller_tone_done, Toast.LENGTH_LONG).show();
            }
        }));
    }

    private void showSettingsMenu() {
        String[] items = new String[]{
                getString(R.string.controller_sensitivity),
                getString(R.string.controller_box_size),
                getString(R.string.controller_pattern_position),
                getString(R.string.controller_keyboard_input),
                getString(R.string.updates_and_help),
                getString(R.string.diagnostics_title)
        };
        new android.app.AlertDialog.Builder(this)
                .setTitle(R.string.controller_settings)
                .setItems(items, (dialog, which) -> {
                    if (which == 0) {
                        showSensitivityDialog();
                    } else if (which == 1) {
                        showPointerBoxDialog();
                    } else if (which == 2) {
                        showPatternPositionDialog();
                    } else if (which == 3) {
                        showKeyboardDialog();
                    } else if (which == 5) {
                        DiagLog.showDialog(this);
                    } else {
                        startActivity(new Intent(this, UpdateActivity.class));
                    }
                })
                .setNegativeButton(R.string.close, null)
                .show();
    }

    private void sendPattern(int[] pattern) {
        float centerY = Prefs.getPatternCenterY(this);
        ArrayList<Float> xs = new ArrayList<>();
        ArrayList<Float> ys = new ArrayList<>();
        ArrayList<Integer> ts = new ArrayList<>();
        int time = 0;
        for (int i = 0; i < pattern.length; i++) {
            int dot = pattern[i];
            float x = 0.5f + (dot % 3 - 1) * DeviceOutlineView.PATTERN_X_SPACING;
            float y = centerY + (dot / 3 - 1) * DeviceOutlineView.PATTERN_Y_SPACING;
            if (i > 0) {
                int previous = pattern[i - 1];
                float px = 0.5f + (previous % 3 - 1) * DeviceOutlineView.PATTERN_X_SPACING;
                float py = centerY + (previous / 3 - 1) * DeviceOutlineView.PATTERN_Y_SPACING;
                time += 70;
                xs.add((px + x) / 2f);
                ys.add((py + y) / 2f);
                ts.add(time);
            }
            time += 140;
            xs.add(x);
            ys.add(y);
            ts.add(time);
        }
        time += 120;
        xs.add(xs.get(xs.size() - 1));
        ys.add(ys.get(ys.size() - 1));
        ts.add(time);

        float[] xa = new float[xs.size()];
        float[] ya = new float[ys.size()];
        int[] ta = new int[ts.size()];
        for (int i = 0; i < xs.size(); i++) {
            xa[i] = xs.get(i);
            ya[i] = ys.get(i);
            ta[i] = ts.get(i);
        }
        if (client != null) {
            client.sendGesture(xa, ya, ta);
        }
    }

    private void showKeyboardDialog() {
        LinearLayout content = new LinearLayout(this);
        content.setOrientation(LinearLayout.VERTICAL);
        int padding = Math.round(20f * getResources().getDisplayMetrics().density);
        content.setPadding(padding, padding / 2, padding, 0);

        TextView message = new TextView(this);
        message.setText(R.string.controller_keyboard_message);
        message.setTextColor(getColor(R.color.text_secondary));
        message.setTextSize(14f);
        content.addView(message);

        EditText input = new EditText(this);
        input.setHint(R.string.controller_keyboard_hint);
        input.setSingleLine(true);
        input.setInputType(InputType.TYPE_CLASS_TEXT);
        content.addView(input);

        android.app.AlertDialog dialog = new android.app.AlertDialog.Builder(this)
                .setTitle(R.string.controller_keyboard_input)
                .setView(content)
                .setPositiveButton(R.string.controller_send, null)
                .setNegativeButton(R.string.controller_cancel, null)
                .create();
        dialog.show();
        dialog.getButton(android.app.AlertDialog.BUTTON_POSITIVE).setOnClickListener(v -> {
            String text = input.getText().toString();
            if (text.isEmpty()) {
                return;
            }
            if (client == null || !client.isConnected()) {
                Toast.makeText(this, R.string.controller_status_disconnected,
                        Toast.LENGTH_SHORT).show();
                return;
            }
            client.sendText(text);
            dialog.dismiss();
        });
    }

    private void showPatternPositionDialog() {
        float current = Prefs.getPatternCenterY(this);
        LinearLayout content = new LinearLayout(this);
        content.setOrientation(LinearLayout.VERTICAL);
        int padding = Math.round(20f * getResources().getDisplayMetrics().density);
        content.setPadding(padding, padding / 2, padding, 0);

        TextView message = new TextView(this);
        message.setText(R.string.controller_pattern_position_message);
        message.setTextColor(getColor(R.color.text_secondary));
        message.setTextSize(14f);
        content.addView(message);

        final SeekBar seekBar = new SeekBar(this);
        seekBar.setMax(50);
        seekBar.setProgress(Math.round((current - 0.4f) * 100f));
        content.addView(seekBar);

        TextView value = new TextView(this);
        value.setText(String.format(java.util.Locale.US, "%.0f%%", current * 100f));
        value.setTextColor(getColor(R.color.accent_dark));
        value.setTextSize(16f);
        value.setGravity(Gravity.CENTER);
        content.addView(value);
        seekBar.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            @Override
            public void onProgressChanged(SeekBar bar, int progress, boolean fromUser) {
                float y = 0.4f + progress / 100f;
                value.setText(String.format(java.util.Locale.US, "%.0f%%", y * 100f));
                outlineView.setPatternCenterY(y);
            }

            @Override
            public void onStartTrackingTouch(SeekBar bar) {
            }

            @Override
            public void onStopTrackingTouch(SeekBar bar) {
            }
        });

        new android.app.AlertDialog.Builder(this)
                .setTitle(R.string.controller_pattern_position)
                .setView(content)
                .setPositiveButton(R.string.controller_save, (dialog, which) -> {
                    float y = 0.4f + seekBar.getProgress() / 100f;
                    Prefs.setPatternCenterY(this, y);
                    outlineView.setPatternCenterY(y);
                })
                .setNegativeButton(R.string.cancel, (dialog, which) ->
                        outlineView.setPatternCenterY(Prefs.getPatternCenterY(this)))
                .show();
    }

    private void showPointerBoxDialog() {
        float current = Prefs.getPointerBoxScale(this);
        LinearLayout content = new LinearLayout(this);
        content.setOrientation(LinearLayout.VERTICAL);
        int padding = Math.round(20f * getResources().getDisplayMetrics().density);
        content.setPadding(padding, padding / 2, padding, 0);

        TextView message = new TextView(this);
        message.setText(R.string.controller_box_size_message);
        message.setTextColor(getColor(R.color.text_secondary));
        message.setTextSize(14f);
        content.addView(message);

        final SeekBar seekBar = new SeekBar(this);
        seekBar.setMax(18);
        seekBar.setProgress(Math.round((current - 0.5f) * 20f));
        content.addView(seekBar);

        TextView value = new TextView(this);
        value.setText(String.format(java.util.Locale.US, "%.0f%%", current * 100f));
        value.setTextColor(getColor(R.color.accent_dark));
        value.setTextSize(16f);
        value.setGravity(Gravity.CENTER);
        content.addView(value);
        seekBar.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            @Override
            public void onProgressChanged(SeekBar bar, int progress, boolean fromUser) {
                float scale = 0.5f + progress / 20f;
                value.setText(String.format(java.util.Locale.US, "%.0f%%", scale * 100f));
                outlineView.setPointerBoxScale(scale);
            }

            @Override
            public void onStartTrackingTouch(SeekBar bar) {
            }

            @Override
            public void onStopTrackingTouch(SeekBar bar) {
            }
        });

        new android.app.AlertDialog.Builder(this)
                .setTitle(R.string.controller_box_size)
                .setView(content)
                .setPositiveButton(R.string.controller_save, (dialog, which) -> {
                    float scale = 0.5f + seekBar.getProgress() / 20f;
                    Prefs.setPointerBoxScale(this, scale);
                    outlineView.setPointerBoxScale(scale);
                })
                .setNegativeButton(R.string.cancel, (dialog, which) ->
                        outlineView.setPointerBoxScale(Prefs.getPointerBoxScale(this)))
                .show();
    }

    private void showSensitivityDialog() {
        float current = Prefs.getSensitivity(this);
        LinearLayout content = new LinearLayout(this);
        content.setOrientation(LinearLayout.VERTICAL);
        int padding = Math.round(20f * getResources().getDisplayMetrics().density);
        content.setPadding(padding, padding / 2, padding, 0);

        TextView message = new TextView(this);
        message.setText(R.string.controller_sensitivity_message);
        message.setTextColor(getColor(R.color.text_secondary));
        message.setTextSize(14f);
        content.addView(message);

        final SeekBar seekBar = new SeekBar(this);
        seekBar.setMax(26);
        seekBar.setProgress(Math.round((current - 0.4f) * 10f));
        content.addView(seekBar);

        TextView value = new TextView(this);
        value.setText(String.format(java.util.Locale.US, "%.1f×", current));
        value.setTextColor(getColor(R.color.accent_dark));
        value.setTextSize(16f);
        value.setGravity(Gravity.CENTER);
        content.addView(value);
        seekBar.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            @Override
            public void onProgressChanged(SeekBar bar, int progress, boolean fromUser) {
                value.setText(String.format(java.util.Locale.US, "%.1f×", 0.4f + progress / 10f));
            }

            @Override
            public void onStartTrackingTouch(SeekBar bar) {
            }

            @Override
            public void onStopTrackingTouch(SeekBar bar) {
            }
        });

        new android.app.AlertDialog.Builder(this)
                .setTitle(R.string.controller_sensitivity)
                .setView(content)
                .setPositiveButton(R.string.controller_save, (dialog, which) ->
                        Prefs.setSensitivity(this, 0.4f + seekBar.getProgress() / 10f))
                .setNegativeButton(R.string.cancel, null)
                .show();
    }
}
