package com.touchbridge;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.bluetooth.BluetoothDevice;
import android.content.Context;
import android.content.Intent;
import android.content.pm.ServiceInfo;
import android.os.Build;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import android.os.PowerManager;

import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.IOException;

public class ReceiverService extends Service {
    public static final String ACTION_START = "com.touchbridge.action.START";
    public static final String ACTION_STOP = "com.touchbridge.action.STOP";
    public static final String ACTION_RESTART = "com.touchbridge.action.RESTART";
    public static final String ACTION_REFRESH = "com.touchbridge.action.REFRESH";
    public static final String ACTION_SYNC = "com.touchbridge.action.SYNC";
    public static final String ACTION_KEEPALIVE = "com.touchbridge.action.KEEPALIVE";

    private static final String CHANNEL_ID = "touchbridge_receiver";
    private static final int NOTIFICATION_ID = 4101;
    private static final long RESCUE_COOLDOWN_MS = 15000L;
    private static final long KEEPALIVE_MS = 10L * 60L * 1000L;
    private static volatile Status status = new Status();
    private static volatile ReceiverService instance;

    private final Handler mainHandler = new Handler(Looper.getMainLooper());
    private final Runnable soundRecheck = this::refreshSoundRescue;
    private BluetoothServer server;
    private SoundRescueListener soundRescue;
    private PowerManager.WakeLock soundWakeLock;
    private boolean started;
    private boolean foregroundStarted;
    private long rescueCooldownUntil;
    /** Protocol version the connected client negotiated in HELLO (0 = unknown/old). */
    private volatile int clientProtocolVersion;
    private volatile long lastBatterySentMs;
    private android.content.BroadcastReceiver systemReceiver;

    public static final class Status {
        public boolean running;
        public boolean listening;
        public boolean connected;
        public boolean accessibility;
        public boolean soundListening;
        public String clientName = "";
        public String error = "";
        public String soundError = "";

        public Status() {
        }

        public Status(Status other) {
            running = other.running;
            listening = other.listening;
            connected = other.connected;
            accessibility = other.accessibility;
            soundListening = other.soundListening;
            clientName = other.clientName;
            error = other.error;
            soundError = other.soundError;
        }
    }

    public static boolean isRunning() {
        ReceiverService local = instance;
        return local != null && status.running;
    }

    public static Status getStatus() {
        synchronized (ReceiverService.class) {
            Status copy = new Status(status);
            copy.accessibility = ReceiverAccessibilityService.isConnected();
            return copy;
        }
    }

    public static void start(Context context) {
        Prefs.setReceiverEnabled(context, true);
        Intent intent = new Intent(context, ReceiverService.class);
        intent.setAction(ACTION_START);
        try {
            context.startForegroundService(intent);
        } catch (Throwable ignored) {
            // On Android 12+ this can be blocked when called from the background.
        }
    }

    public static void stop(Context context) {
        Prefs.setReceiverEnabled(context, false);
        context.stopService(new Intent(context, ReceiverService.class));
    }

    public static void refresh(Context context) {
        if (instance == null) {
            return;
        }
        Intent intent = new Intent(context, ReceiverService.class);
        intent.setAction(ACTION_REFRESH);
        try {
            context.startService(intent);
        } catch (Throwable ignored) {
        }
    }

    /**
     * Re-applies the foreground service type. Call this from a visible screen
     * after the sound rescue switch changes, so Android can grant microphone
     * access to the background receiver.
     */
    public static void sync(Context context) {
        if (!Prefs.isReceiverEnabled(context)) {
            return;
        }
        Intent intent = new Intent(context, ReceiverService.class);
        intent.setAction(ACTION_SYNC);
        try {
            context.startForegroundService(intent);
        } catch (Throwable ignored) {
        }
    }

    @Override
    public void onCreate() {
        super.onCreate();
        instance = this;
        DiagLog.init(this);
        DiagLog.log(this, "RECEIVER", "service onCreate (process start)",
                "ignoringBatteryOpt=" + isIgnoringBatteryOptimizations()
                        + " receiverEnabled=" + Prefs.isReceiverEnabled(this));
        registerSystemReceiver();
        createNotificationChannel();
        updateStatus(s -> s.running = true);
    }

    private boolean isIgnoringBatteryOptimizations() {
        try {
            PowerManager pm = (PowerManager) getSystemService(POWER_SERVICE);
            return pm != null && pm.isIgnoringBatteryOptimizations(getPackageName());
        } catch (Throwable ignored) {
            return false;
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
                public void onReceive(Context context, Intent intent) {
                    if (intent == null || intent.getAction() == null) {
                        return;
                    }
                    String detail = "";
                    if (android.bluetooth.BluetoothAdapter.ACTION_STATE_CHANGED.equals(intent.getAction())) {
                        int state = intent.getIntExtra(android.bluetooth.BluetoothAdapter.EXTRA_STATE, -1);
                        int prev = intent.getIntExtra(android.bluetooth.BluetoothAdapter.EXTRA_PREVIOUS_STATE, -1);
                        detail = "btState " + prev + "->" + state
                                + " (10=off 11=turning_on 12=on 13=turning_off)";
                    } else if (intent.getAction().contains("ACL")) {
                        detail = String.valueOf(intent.getParcelableExtra(
                                android.bluetooth.BluetoothDevice.EXTRA_DEVICE));
                    }
                    DiagLog.log(context, "RECEIVER", "broadcast " + intent.getAction(), detail);
                }
            };
            registerReceiver(systemReceiver, filter, Context.RECEIVER_NOT_EXPORTED);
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
    public int onStartCommand(Intent intent, int flags, int startId) {
        String action = intent == null ? ACTION_START : intent.getAction();
        DiagLog.log(this, "RECEIVER", "service onStartCommand action=" + action,
                "connected=" + getStatus().connected + " listening=" + getStatus().listening
                        + " ignoringBatteryOpt=" + isIgnoringBatteryOptimizations());
        if (ACTION_STOP.equals(action)) {
            Prefs.setReceiverEnabled(this, false);
            cancelKeepalive();
            stopSelf();
            return START_NOT_STICKY;
        }

        ensureForeground(ACTION_SYNC.equals(action));
        if (!started) {
            started = true;
            startServer();
            // Background update check (throttled daily) so a newer build can be
            // downloaded even while this phone's screen is unresponsive.
            UpdateManager.autoCheckAndDownload(this);
        }
        if (ACTION_SYNC.equals(action)) {
            stopSoundRescue();
        }
        if (ACTION_RESTART.equals(action)) {
            restartServer();
        } else if (ACTION_REFRESH.equals(action) || ACTION_SYNC.equals(action)) {
            refreshSoundRescue();
        } else if (ACTION_KEEPALIVE.equals(action)) {
            DiagLog.log(this, "RECEIVER", "keepalive alarm fired",
                    "connected=" + getStatus().connected + " listening=" + getStatus().listening
                            + " ignoringBatteryOpt=" + isIgnoringBatteryOptimizations());
            // Wake-up ping from AlarmManager: keep the service alive and make sure
            // the Bluetooth server is listening (Realme power saving may have
            // paused/killed background work).
            if (server == null) {
                startServer();
            } else if (!server.isConnected() && !getStatus().listening) {
                server.restart();
            }
            refreshSoundRescue();
        }
        updateNotification();
        scheduleKeepalive();
        return START_STICKY;
    }

    @Override
    public void onTaskRemoved(Intent rootIntent) {
        DiagLog.log(this, "RECEIVER", "onTaskRemoved (task swiped/killed)",
                "receiverEnabled=" + Prefs.isReceiverEnabled(this));
        // ColorOS/Realme can swipe-kill the task; if the user didn't stop the
        // receiver, ask the system to restart it.
        if (Prefs.isReceiverEnabled(this)) {
            scheduleServiceRestart(1500L);
        }
        super.onTaskRemoved(rootIntent);
    }

    private void scheduleServiceRestart(long delayMs) {
        try {
            Intent restart = new Intent(getApplicationContext(), ReceiverService.class);
            restart.setAction(ACTION_START);
            android.app.AlarmManager am =
                    (android.app.AlarmManager) getSystemService(Context.ALARM_SERVICE);
            PendingIntent pi = PendingIntent.getService(getApplicationContext(), 4103,
                    restart, PendingIntent.FLAG_ONE_SHOT | PendingIntent.FLAG_IMMUTABLE);
            if (am == null) {
                return;
            }
            long when = android.os.SystemClock.elapsedRealtime() + delayMs;
            try {
                am.setExactAndAllowWhileIdle(android.app.AlarmManager.ELAPSED_REALTIME_WAKEUP, when, pi);
            } catch (Throwable noExact) {
                am.setAndAllowWhileIdle(android.app.AlarmManager.ELAPSED_REALTIME_WAKEUP, when, pi);
            }
        } catch (Throwable ignored) {
        }
    }

    private void scheduleKeepalive() {
        if (!Prefs.isReceiverEnabled(this)) {
            cancelKeepalive();
            return;
        }
        try {
            Intent keepalive = new Intent(getApplicationContext(), ReceiverService.class);
            keepalive.setAction(ACTION_KEEPALIVE);
            android.app.AlarmManager am =
                    (android.app.AlarmManager) getSystemService(Context.ALARM_SERVICE);
            PendingIntent pi = PendingIntent.getService(getApplicationContext(), 4104,
                    keepalive, PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
            if (am == null) {
                return;
            }
            long when = android.os.SystemClock.elapsedRealtime() + KEEPALIVE_MS;
            try {
                am.setExactAndAllowWhileIdle(android.app.AlarmManager.ELAPSED_REALTIME_WAKEUP, when, pi);
            } catch (Throwable noExact) {
                am.setAndAllowWhileIdle(android.app.AlarmManager.ELAPSED_REALTIME_WAKEUP, when, pi);
            }
        } catch (Throwable ignored) {
        }
    }

    private void cancelKeepalive() {
        try {
            Intent keepalive = new Intent(getApplicationContext(), ReceiverService.class);
            keepalive.setAction(ACTION_KEEPALIVE);
            android.app.AlarmManager am =
                    (android.app.AlarmManager) getSystemService(Context.ALARM_SERVICE);
            PendingIntent pi = PendingIntent.getService(getApplicationContext(), 4104,
                    keepalive, PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
            if (am != null) {
                am.cancel(pi);
            }
        } catch (Throwable ignored) {
        }
    }

    @Override
    public void onDestroy() {
        boolean shouldRestart = Prefs.isReceiverEnabled(this);
        DiagLog.log(this, "RECEIVER", "service onDestroy",
                "shouldRestart(alarm)=" + shouldRestart
                        + " ignoringBatteryOpt=" + isIgnoringBatteryOptimizations());
        unregisterSystemReceiver();
        mainHandler.removeCallbacks(soundRecheck);
        stopSoundRescue();
        releaseSoundWakeLock();
        ReceiverAccessibilityService accessibility = ReceiverAccessibilityService.get();
        if (accessibility != null) {
            accessibility.hideCursor();
        }
        if (server != null) {
            server.stop();
            server = null;
        }
        instance = null;
        updateStatus(s -> {
            s.running = false;
            s.listening = false;
            s.connected = false;
            s.soundListening = false;
            s.clientName = "";
        });
        if (foregroundStarted) {
            stopForeground(STOP_FOREGROUND_REMOVE);
            foregroundStarted = false;
        }
        super.onDestroy();
        if (shouldRestart) {
            // Schedule via AlarmManager: direct starts from background can be
            // blocked on Android 12+ / OEM power savers.
            scheduleServiceRestart(1500L);
        }
    }

    @Override
    public IBinder onBind(Intent intent) {
        return null;
    }

    private void ensureForeground(boolean refreshType) {
        if (foregroundStarted && !refreshType) {
            return;
        }
        boolean wasForeground = foregroundStarted;
        Notification notification = buildNotification();
        int type = ServiceInfo.FOREGROUND_SERVICE_TYPE_CONNECTED_DEVICE;
        if (Prefs.isSoundRescueEnabled(this) && Permissions.hasMicrophone(this)) {
            type |= ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE;
        }
        try {
            startForeground(NOTIFICATION_ID, notification, type);
            foregroundStarted = true;
        } catch (Throwable firstError) {
            try {
                startForeground(NOTIFICATION_ID, notification,
                        ServiceInfo.FOREGROUND_SERVICE_TYPE_CONNECTED_DEVICE);
                foregroundStarted = true;
            } catch (Throwable secondError) {
                try {
                    startForeground(NOTIFICATION_ID, notification);
                    foregroundStarted = true;
                } catch (Throwable ignored) {
                    foregroundStarted = wasForeground;
                }
            }
        }
    }

    private void startServer() {
        if (server != null) {
            return;
        }
        server = new BluetoothServer(this, new BluetoothServer.Listener() {
            @Override
            public void onListening() {
                DiagLog.log(ReceiverService.this, "RECEIVER", "server onListening", "");
                updateStatus(s -> {
                    s.running = true;
                    s.listening = true;
                    s.connected = false;
                    s.clientName = "";
                    s.error = "";
                });
                mainHandler.post(() -> refreshSoundRescue());
                mainHandler.post(() -> updateNotification());
            }

            @Override
            public void onConnected(BluetoothDevice device) {
                DiagLog.log(ReceiverService.this, "RECEIVER", "server onConnected",
                        String.valueOf(device));
                clientProtocolVersion = 0;
                lastBatterySentMs = 0L;
                updateStatus(s -> {
                    s.running = true;
                    s.listening = false;
                    s.connected = true;
                    s.clientName = server == null ? "" : server.getClientName();
                    s.error = "";
                });
                mainHandler.post(() -> stopSoundRescue());
                mainHandler.post(() -> updateNotification());
                ReceiverAccessibilityService accessibility = ReceiverAccessibilityService.get();
                if (accessibility != null) {
                    accessibility.showCursor();
                }
            }

            @Override
            public void onDisconnected() {
                DiagLog.log(ReceiverService.this, "RECEIVER", "server onDisconnected",
                        "clientProtocol=" + clientProtocolVersion);
                updateStatus(s -> {
                    s.connected = false;
                    s.clientName = "";
                    s.listening = true;
                });
                ReceiverAccessibilityService accessibility = ReceiverAccessibilityService.get();
                if (accessibility != null) {
                    accessibility.hideCursor();
                }
                mainHandler.post(() -> refreshSoundRescue());
                mainHandler.post(() -> updateNotification());
            }

            @Override
            public void onError(String message) {
                updateStatus(s -> {
                    s.listening = false;
                    s.connected = false;
                    s.clientName = "";
                    s.error = message == null ? "Bluetooth error" : message;
                });
                ReceiverAccessibilityService accessibility = ReceiverAccessibilityService.get();
                if (accessibility != null) {
                    accessibility.hideCursor();
                }
                mainHandler.post(() -> updateNotification());
            }

            @Override
            public void onCommand(byte command, DataInputStream in, DataOutputStream out) throws IOException {
                handleCommand(command, in, out);
            }
        });
        server.start();
    }

    private void restartServer() {
        if (server == null) {
            startServer();
        } else {
            server.restart();
        }
    }

    private void handleCommand(byte command, DataInputStream in, DataOutputStream out) throws IOException {
        ReceiverAccessibilityService accessibility = ReceiverAccessibilityService.get();
        switch (command) {
            case Protocol.CMD_HELLO:
                clientProtocolVersion = in.readInt();
                out.writeByte(Protocol.CMD_WELCOME);
                out.writeInt(Protocol.VERSION);
                out.writeInt(getResources().getDisplayMetrics().widthPixels);
                out.writeInt(getResources().getDisplayMetrics().heightPixels);
                out.writeUTF(Build.MODEL == null ? "Android" : Build.MODEL);
                out.writeByte(Protocol.CMD_RESCUE_PIN);
                out.writeUTF(Prefs.getRescuePin(this));
                if (clientProtocolVersion >= 2) {
                    writeBattery(out);
                }
                break;
            case Protocol.CMD_MOVE:
                float dx = in.readFloat();
                float dy = in.readFloat();
                if (accessibility != null) {
                    accessibility.moveCursor(dx, dy);
                }
                break;
            case Protocol.CMD_CLICK:
                if (accessibility != null) {
                    accessibility.click();
                }
                break;
            case Protocol.CMD_LONG_PRESS:
                if (accessibility != null) {
                    accessibility.longPress();
                }
                break;
            case Protocol.CMD_SCROLL:
                float scroll = in.readFloat();
                if (accessibility != null) {
                    accessibility.scroll(scroll);
                }
                break;
            case Protocol.CMD_KEY:
                int key = in.readByte();
                if (accessibility != null) {
                    accessibility.globalAction(globalActionFor(key));
                }
                break;
            case Protocol.CMD_WAKE:
                wakeScreen(accessibility);
                break;
            case Protocol.CMD_TEXT:
                String typed = in.readUTF();
                if (accessibility != null) {
                    accessibility.typeText(typed);
                }
                break;
            case Protocol.CMD_MOVE_ABS:
                float absX = in.readFloat();
                float absY = in.readFloat();
                if (accessibility != null) {
                    accessibility.moveCursorTo(absX, absY);
                }
                out.writeByte(Protocol.CMD_CURSOR);
                out.writeFloat(absX);
                out.writeFloat(absY);
                break;
            case Protocol.CMD_DRAG:
                int dragCount = in.readInt();
                if (dragCount > 0 && dragCount <= 512) {
                    float[] dragXs = new float[dragCount];
                    float[] dragYs = new float[dragCount];
                    int[] dragTs = new int[dragCount];
                    for (int i = 0; i < dragCount; i++) {
                        dragXs[i] = in.readFloat();
                        dragYs[i] = in.readFloat();
                        dragTs[i] = in.readInt();
                    }
                    if (accessibility != null) {
                        accessibility.dragPath(dragXs, dragYs, dragTs);
                    }
                }
                break;
            case Protocol.CMD_GESTURE:
                int pointCount = in.readInt();
                if (pointCount > 0 && pointCount <= 512) {
                    float[] xs = new float[pointCount];
                    float[] ys = new float[pointCount];
                    int[] ts = new int[pointCount];
                    for (int i = 0; i < pointCount; i++) {
                        xs[i] = in.readFloat();
                        ys[i] = in.readFloat();
                        ts[i] = in.readInt();
                    }
                    if (accessibility != null) {
                        accessibility.gesturePath(xs, ys, ts);
                    }
                    out.writeByte(Protocol.CMD_CURSOR);
                    out.writeFloat(xs[pointCount - 1]);
                    out.writeFloat(ys[pointCount - 1]);
                }
                break;
            case Protocol.CMD_PING:
                long timestamp = in.readLong();
                out.writeByte(Protocol.CMD_PONG);
                out.writeLong(timestamp);
                if (clientProtocolVersion >= 2
                        && System.currentTimeMillis() - lastBatterySentMs >= 30000L) {
                    writeBattery(out);
                }
                break;
            default:
                break;
        }
    }

    private void writeBattery(DataOutputStream out) throws IOException {
        BatteryReader.Info info = BatteryReader.read(this);
        out.writeByte(Protocol.CMD_BATTERY);
        out.writeInt(info.percent);
        out.writeInt(info.plugged);
        out.writeInt(info.voltageMv);
        out.writeLong(info.energyNwh);
        lastBatterySentMs = System.currentTimeMillis();
    }

    private static int globalActionFor(int key) {
        switch (key) {
            case Protocol.KEY_HOME:
                return android.accessibilityservice.AccessibilityService.GLOBAL_ACTION_HOME;
            case Protocol.KEY_RECENTS:
                return android.accessibilityservice.AccessibilityService.GLOBAL_ACTION_RECENTS;
            case Protocol.KEY_NOTIFICATIONS:
                return android.accessibilityservice.AccessibilityService.GLOBAL_ACTION_NOTIFICATIONS;
            case Protocol.KEY_BACK:
            default:
                return android.accessibilityservice.AccessibilityService.GLOBAL_ACTION_BACK;
        }
    }

    private void refreshSoundRescue() {
        if (instance != this) {
            return;
        }
        if (!Prefs.isSoundRescueEnabled(this)) {
            stopSoundRescue();
            return;
        }
        if (server != null && server.isConnected()) {
            stopSoundRescue();
            return;
        }
        long now = android.os.SystemClock.elapsedRealtime();
        if (now < rescueCooldownUntil) {
            mainHandler.removeCallbacks(soundRecheck);
            mainHandler.postDelayed(soundRecheck,
                    Math.max(300L, rescueCooldownUntil - now + 300L));
            return;
        }
        if (soundRescue != null && soundRescue.isRunning()) {
            acquireSoundWakeLock();
            return;
        }
        if (!Permissions.hasMicrophone(this)) {
            updateStatus(s -> s.soundError = getString(R.string.rescue_mic_permission));
            return;
        }
        soundRescue = new SoundRescueListener(this, Prefs.getRescuePin(this),
                new SoundRescueListener.Listener() {
                    @Override
                    public void onRescue() {
                        mainHandler.post(ReceiverService.this::onSoundRescue);
                    }

            @Override
            public void onError(String message) {
                updateStatus(s -> {
                    s.soundListening = false;
                    s.soundError = message == null ? "Microphone error" : message;
                });
                releaseSoundWakeLock();
                mainHandler.post(() -> updateNotification());
            }
                });
        soundRescue.start();
        boolean listening = soundRescue.isRunning();
        if (listening) {
            acquireSoundWakeLock();
        } else {
            releaseSoundWakeLock();
        }
        updateStatus(s -> {
            s.soundListening = listening;
            s.soundError = listening ? "" : "Sound rescue could not start";
        });
        mainHandler.post(() -> updateNotification());
    }

    private void stopSoundRescue() {
        if (soundRescue != null) {
            soundRescue.stop();
            soundRescue = null;
        }
        releaseSoundWakeLock();
        updateStatus(s -> s.soundListening = false);
    }

    private void onSoundRescue() {
        stopSoundRescue();
        rescueCooldownUntil = android.os.SystemClock.elapsedRealtime() + RESCUE_COOLDOWN_MS;
        mainHandler.removeCallbacks(soundRecheck);
        mainHandler.postDelayed(soundRecheck, RESCUE_COOLDOWN_MS + 500L);
        updateStatus(s -> {
            s.error = "";
            s.soundError = "";
        });
        wakeScreen(ReceiverAccessibilityService.get());
        restartServer();
        updateNotification(notificationWithText(getString(R.string.notification_sound_detected)));
    }

    private void acquireSoundWakeLock() {
        if (soundWakeLock != null && soundWakeLock.isHeld()) {
            return;
        }
        try {
            PowerManager powerManager = (PowerManager) getSystemService(POWER_SERVICE);
            if (powerManager == null) {
                return;
            }
            PowerManager.WakeLock lock = powerManager.newWakeLock(
                    PowerManager.PARTIAL_WAKE_LOCK, "TouchBridge:SoundRescue");
            lock.setReferenceCounted(false);
            lock.acquire();
            soundWakeLock = lock;
        } catch (Throwable ignored) {
        }
    }

    private void releaseSoundWakeLock() {
        PowerManager.WakeLock lock = soundWakeLock;
        soundWakeLock = null;
        if (lock != null) {
            try {
                if (lock.isHeld()) {
                    lock.release();
                }
            } catch (Throwable ignored) {
            }
        }
    }

    @SuppressWarnings("deprecation")
    private void wakeScreen(ReceiverAccessibilityService accessibility) {
        if (accessibility != null) {
            accessibility.wakeScreen();
            return;
        }
        try {
            PowerManager powerManager = (PowerManager) getSystemService(POWER_SERVICE);
            if (powerManager != null) {
                PowerManager.WakeLock wakeLock = powerManager.newWakeLock(
                        PowerManager.SCREEN_BRIGHT_WAKE_LOCK
                                | PowerManager.ACQUIRE_CAUSES_WAKEUP
                                | PowerManager.ON_AFTER_RELEASE,
                        "TouchBridge:ReceiverWake");
                wakeLock.acquire(12000L);
            }
        } catch (Throwable ignored) {
        }
    }

    private void createNotificationChannel() {
        NotificationManager manager = (NotificationManager) getSystemService(NOTIFICATION_SERVICE);
        if (manager == null) {
            return;
        }
        NotificationChannel channel = new NotificationChannel(
                CHANNEL_ID,
                getString(R.string.notification_channel_receiver),
                NotificationManager.IMPORTANCE_LOW);
        channel.setDescription(getString(R.string.notification_channel_receiver_desc));
        manager.createNotificationChannel(channel);
    }

    private Notification buildNotification() {
        Intent openIntent = new Intent(this, ReceiverActivity.class);
        PendingIntent openPending = PendingIntent.getActivity(
                this, 0, openIntent,
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
        Intent stopIntent = new Intent(this, ReceiverService.class);
        stopIntent.setAction(ACTION_STOP);
        PendingIntent stopPending = PendingIntent.getService(
                this, 1, stopIntent,
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);

        return new Notification.Builder(this, CHANNEL_ID)
                .setSmallIcon(R.drawable.ic_notification)
                .setContentTitle(getString(R.string.notification_title))
                .setContentText(notificationText())
                .setContentIntent(openPending)
                .setOngoing(true)
                .setOnlyAlertOnce(true)
                .addAction(new Notification.Action.Builder(
                        null, getString(R.string.notification_stop), stopPending).build())
                .build();
    }

    private Notification notificationWithText(String text) {
        Intent openIntent = new Intent(this, ReceiverActivity.class);
        PendingIntent openPending = PendingIntent.getActivity(
                this, 0, openIntent,
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
        return new Notification.Builder(this, CHANNEL_ID)
                .setSmallIcon(R.drawable.ic_notification)
                .setContentTitle(getString(R.string.notification_title))
                .setContentText(text)
                .setContentIntent(openPending)
                .setOngoing(true)
                .setOnlyAlertOnce(true)
                .build();
    }

    private String notificationText() {
        Status snapshot = getStatus();
        if (snapshot.connected) {
            return getString(R.string.notification_connected, snapshot.clientName);
        }
        if (!snapshot.error.isEmpty()) {
            return snapshot.error;
        }
        if (!snapshot.accessibility) {
            return getString(R.string.notification_accessibility_off);
        }
        if (snapshot.soundListening) {
            return getString(R.string.notification_sound_rescue);
        }
        return getString(R.string.notification_waiting);
    }

    private void updateNotification() {
        updateNotification(buildNotification());
    }

    private void updateNotification(Notification notification) {
        if (!foregroundStarted) {
            return;
        }
        NotificationManager manager = (NotificationManager) getSystemService(NOTIFICATION_SERVICE);
        if (manager != null) {
            manager.notify(NOTIFICATION_ID, notification);
        }
    }

    private static synchronized void updateStatus(StatusUpdater updater) {
        Status next = new Status(status);
        updater.update(next);
        status = next;
    }

    private interface StatusUpdater {
        void update(Status status);
    }
}
