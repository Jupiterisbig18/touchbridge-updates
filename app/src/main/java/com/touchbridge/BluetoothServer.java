package com.touchbridge;

import android.bluetooth.BluetoothAdapter;
import android.bluetooth.BluetoothDevice;
import android.bluetooth.BluetoothServerSocket;
import android.bluetooth.BluetoothSocket;

import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.EOFException;
import java.io.IOException;

public final class BluetoothServer {
    public interface Listener {
        void onListening();

        void onConnected(BluetoothDevice device);

        void onDisconnected();

        void onError(String message);

        void onCommand(byte command, DataInputStream in, DataOutputStream out) throws IOException;
    }

    private final android.content.Context context;
    private final Listener listener;
    private volatile boolean running;
    private volatile int generation;
    private Thread thread;
    private volatile BluetoothServerSocket serverSocket;
    private volatile BluetoothSocket clientSocket;
    private volatile String clientName = "";

    public BluetoothServer(Listener listener) {
        this(null, listener);
    }

    public BluetoothServer(android.content.Context context, Listener listener) {
        this.context = context == null ? null : context.getApplicationContext();
        this.listener = listener;
        if (this.context != null) {
            DiagLog.init(this.context);
        }
    }

    private void diag(String event, String detail) {
        DiagLog.log(context, "RECEIVER", event, detail);
    }

    public boolean isConnected() {
        return clientSocket != null && clientSocket.isConnected();
    }

    public String getClientName() {
        return clientName;
    }

    public void start() {
        if (running) {
            return;
        }
        diag("server start() requested", "");
        running = true;
        final int token = ++generation;
        thread = new Thread(() -> runServer(token), "TouchBridge-BluetoothServer");
        thread.start();
    }

    public void stop() {
        diag("server stop() closing locally", "client=" + clientName);
        running = false;
        generation++;
        closeQuietly(serverSocket);
        closeQuietly(clientSocket);
        serverSocket = null;
        clientSocket = null;
        Thread local = thread;
        thread = null;
        if (local != null) {
            local.interrupt();
            try {
                local.join(1200);
            } catch (InterruptedException ignored) {
                Thread.currentThread().interrupt();
            }
        }
    }

    public void restart() {
        diag("server restart() requested", "");
        stop();
        start();
    }

    private boolean isCurrent(int token) {
        return running && token == generation;
    }

    private void runServer(int token) {
        while (isCurrent(token)) {
            BluetoothAdapter adapter;
            try {
                adapter = BluetoothAdapter.getDefaultAdapter();
            } catch (SecurityException error) {
                reportError(token, "Bluetooth permission is missing");
                sleepBeforeRetry(token);
                continue;
            }
            if (adapter == null) {
                reportError(token, "Bluetooth is not available");
                sleepBeforeRetry(token);
                continue;
            }
            try {
                if (!adapter.isEnabled()) {
                    reportError(token, "Bluetooth is off");
                    sleepBeforeRetry(token);
                    continue;
                }
            } catch (SecurityException error) {
                reportError(token, "Bluetooth permission is missing");
                sleepBeforeRetry(token);
                continue;
            }

            try (BluetoothServerSocket listening = adapter.listenUsingRfcommWithServiceRecord(
                    Protocol.SERVICE_NAME, Protocol.SERVICE_UUID)) {
                serverSocket = listening;
                if (!isCurrent(token)) {
                    break;
                }
                listener.onListening();
                diag("server listening (accept loop)", "");
                while (isCurrent(token)) {
                    BluetoothSocket socket = listening.accept();
                    if (socket == null) {
                        continue;
                    }
                    if (!isCurrent(token)) {
                        closeQuietly(socket);
                        break;
                    }
                    BluetoothDevice device = socket.getRemoteDevice();
                    boolean bonded;
                    try {
                        bonded = device.getBondState() == BluetoothDevice.BOND_BONDED;
                    } catch (SecurityException error) {
                        bonded = false;
                    }
                    if (!bonded) {
                        diag("accept(): rejected unbonded device", safeName(device));
                        closeQuietly(socket);
                        continue;
                    }
                    diag("accept(): bonded controller connected", safeName(device));
                    handleConnection(token, socket);
                }
            } catch (SecurityException error) {
                diag("accept loop SecurityException", String.valueOf(error.getMessage()));
                reportError(token, "Bluetooth permission is missing");
                sleepBeforeRetry(token);
            } catch (IOException error) {
                diag("accept loop IOException", error.getClass().getSimpleName()
                        + " current=" + isCurrent(token) + " msg=" + error.getMessage());
                if (isCurrent(token)) {
                    reportError(token, error.getMessage() == null
                            ? "Bluetooth server stopped" : error.getMessage());
                    sleepBeforeRetry(token);
                }
            } finally {
                if (token == generation) {
                    serverSocket = null;
                }
            }
        }
    }

    private void handleConnection(int token, BluetoothSocket socket) {
        if (!isCurrent(token)) {
            closeQuietly(socket);
            return;
        }
        clientSocket = socket;
        String name = "controller";
        try {
            BluetoothDevice device = socket.getRemoteDevice();
            String deviceName = device.getName();
            if (deviceName != null && !deviceName.isEmpty()) {
                name = deviceName;
            }
        } catch (SecurityException ignored) {
        }
        clientName = name;
        if (!isCurrent(token)) {
            closeQuietly(socket);
            clientSocket = null;
            clientName = "";
            return;
        }
        listener.onConnected(socket.getRemoteDevice());

        final long[] lastRead = new long[]{System.currentTimeMillis()};
        final boolean[] watchdogClosed = new boolean[]{false};
        Thread watchdog = new Thread(() -> {
            while (isCurrent(token) && clientSocket == socket) {
                try {
                    Thread.sleep(5000L);
                } catch (InterruptedException ignored) {
                    Thread.currentThread().interrupt();
                    break;
                }
                long silentMs = System.currentTimeMillis() - lastRead[0];
                if (silentMs > 25000L) {
                    watchdogClosed[0] = true;
                    diag("watchdog: no data for " + silentMs
                            + "ms, closing link locally",
                            "we initiated this close (controller may log EOF)");
                    closeQuietly(socket);
                    break;
                }
            }
        }, "TouchBridge-ServerWatchdog");
        watchdog.start();

        String exitCause = "loop ended (server stopped?)";
        try (DataInputStream in = new DataInputStream(socket.getInputStream());
             DataOutputStream out = new DataOutputStream(socket.getOutputStream())) {
            while (isCurrent(token)) {
                byte command;
                try {
                    command = in.readByte();
                } catch (EOFException end) {
                    exitCause = watchdogClosed[0]
                            ? "EOF after our watchdog closed the socket"
                            : "EOF: remote closed the stream (controller closed, app died, or radio dropped)";
                    break;
                }
                lastRead[0] = System.currentTimeMillis();
                listener.onCommand(command, in, out);
                out.flush();
            }
        } catch (IOException error) {
            exitCause = error.getClass().getSimpleName()
                    + (watchdogClosed[0] ? " (after our watchdog close)" : "")
                    + ": " + error.getMessage();
            diag("connection read IOException", exitCause
                    + " lastReadAgeMs=" + (System.currentTimeMillis() - lastRead[0]));
        } finally {
            diag("connection ending", exitCause
                    + " watchdogClosed=" + watchdogClosed[0]
                    + " client=" + clientName);
            closeQuietly(socket);
            watchdog.interrupt();
            if (clientSocket == socket) {
                clientSocket = null;
                clientName = "";
            }
            if (isCurrent(token)) {
                listener.onDisconnected();
            }
        }
    }

    private void sleepBeforeRetry(int token) {
        if (!isCurrent(token)) {
            return;
        }
        try {
            Thread.sleep(2200);
        } catch (InterruptedException ignored) {
            Thread.currentThread().interrupt();
        }
    }

    private void reportError(int token, String message) {
        if (isCurrent(token)) {
            listener.onError(message);
        }
    }

    private static String safeName(BluetoothDevice device) {
        try {
            String name = device.getName();
            String address = device.getAddress();
            return (name == null ? "?" : name) + " (" + (address == null ? "?" : address) + ")";
        } catch (Throwable ignored) {
            return "?";
        }
    }

    private static void closeQuietly(BluetoothServerSocket socket) {
        if (socket != null) {
            try {
                socket.close();
            } catch (IOException ignored) {
            }
        }
    }

    private static void closeQuietly(BluetoothSocket socket) {
        if (socket != null) {
            try {
                socket.close();
            } catch (IOException ignored) {
            }
        }
    }
}
