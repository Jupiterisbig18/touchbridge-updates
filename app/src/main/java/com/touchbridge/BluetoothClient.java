package com.touchbridge;

import android.bluetooth.BluetoothAdapter;
import android.bluetooth.BluetoothDevice;
import android.bluetooth.BluetoothSocket;

import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.LinkedBlockingQueue;

public final class BluetoothClient {
    public interface Listener {
        void onConnected(String deviceName);

        void onWelcome(int protocolVersion, int screenWidth, int screenHeight, String deviceName);

        void onDisconnected(String reason);

        void onError(String message);

        void onCursor(float x, float y);

        void onRescuePin(String pin);

        void onBattery(int percent, int plugged, int voltageMv, long energyNwh);
    }

    private static final int QUEUE_CAPACITY = 2048;

    private final BluetoothDevice device;
    private final Listener listener;
    private final BlockingQueue<byte[]> outbound = new LinkedBlockingQueue<>(QUEUE_CAPACITY);

    private volatile boolean running;
    private volatile boolean connected;
    private volatile boolean senderRunning;
    private volatile long lastReadMs;
    private Thread thread;
    private Thread senderThread;
    private Thread pingThread;
    private BluetoothSocket socket;
    private DataInputStream input;
    private DataOutputStream output;
    private boolean notified;

    public BluetoothClient(BluetoothDevice device, Listener listener) {
        this.device = device;
        this.listener = listener;
    }

    public boolean isConnected() {
        return connected;
    }

    public void connect() {
        if (running) {
            return;
        }
        running = true;
        notified = false;
        thread = new Thread(this::runConnection, "TouchBridge-BluetoothClient");
        thread.start();
    }

    public void close() {
        running = false;
        senderRunning = false;
        connected = false;
        closeQuietly(socket);
        socket = null;
        if (pingThread != null) {
            pingThread.interrupt();
            pingThread = null;
        }
        interruptSender();
        Thread local = thread;
        thread = null;
        if (local != null) {
            local.interrupt();
            try {
                local.join(250);
            } catch (InterruptedException ignored) {
                Thread.currentThread().interrupt();
            }
        }
    }

    public void sendMove(float dx, float dy) {
        ByteBuffer buffer = ByteBuffer.allocate(9);
        buffer.put(Protocol.CMD_MOVE);
        buffer.putFloat(dx);
        buffer.putFloat(dy);
        enqueue(buffer.array());
    }

    public void sendClick() {
        enqueue(new byte[]{Protocol.CMD_CLICK});
    }

    public void sendLongPress() {
        enqueue(new byte[]{Protocol.CMD_LONG_PRESS});
    }

    public void sendScroll(float dy) {
        ByteBuffer buffer = ByteBuffer.allocate(5);
        buffer.put(Protocol.CMD_SCROLL);
        buffer.putFloat(dy);
        enqueue(buffer.array());
    }

    public void sendKey(byte key) {
        enqueue(new byte[]{Protocol.CMD_KEY, key});
    }

    public void sendWake() {
        enqueue(new byte[]{Protocol.CMD_WAKE});
    }

    public void sendText(String text) {
        if (text == null || text.isEmpty()) {
            return;
        }
        byte[] utf;
        try {
            java.io.ByteArrayOutputStream bytes = new java.io.ByteArrayOutputStream();
            new DataOutputStream(bytes).writeUTF(text);
            utf = bytes.toByteArray();
        } catch (IOException error) {
            return;
        }
        byte[] command = new byte[utf.length + 1];
        command[0] = Protocol.CMD_TEXT;
        System.arraycopy(utf, 0, command, 1, utf.length);
        enqueue(command);
    }

    public void sendMoveAbs(float x, float y) {
        ByteBuffer buffer = ByteBuffer.allocate(9);
        buffer.put(Protocol.CMD_MOVE_ABS);
        buffer.putFloat(x);
        buffer.putFloat(y);
        enqueue(buffer.array());
    }

    public void sendDrag(float[] dxs, float[] dys, int[] ts) {
        int count = Math.min(dxs.length, Math.min(dys.length, ts.length));
        if (count <= 0) {
            return;
        }
        ByteBuffer buffer = ByteBuffer.allocate(5 + count * 12);
        buffer.put(Protocol.CMD_DRAG);
        buffer.putInt(count);
        for (int i = 0; i < count; i++) {
            buffer.putFloat(dxs[i]);
            buffer.putFloat(dys[i]);
            buffer.putInt(ts[i]);
        }
        enqueue(buffer.array());
    }

    public void sendGesture(float[] xs, float[] ys, int[] ts) {
        int count = Math.min(xs.length, Math.min(ys.length, ts.length));
        if (count <= 0) {
            return;
        }
        ByteBuffer buffer = ByteBuffer.allocate(5 + count * 12);
        buffer.put(Protocol.CMD_GESTURE);
        buffer.putInt(count);
        for (int i = 0; i < count; i++) {
            buffer.putFloat(xs[i]);
            buffer.putFloat(ys[i]);
            buffer.putInt(ts[i]);
        }
        enqueue(buffer.array());
    }

    public void sendPing() {
        ByteBuffer buffer = ByteBuffer.allocate(9);
        buffer.put(Protocol.CMD_PING);
        buffer.putLong(System.currentTimeMillis());
        enqueue(buffer.array());
    }

    private void enqueue(byte[] command) {
        if (!connected || !senderRunning) {
            return;
        }
        // If the link stalls, drop the oldest input rather than the newest.
        while (!outbound.offer(command)) {
            if (outbound.poll() == null) {
                return;
            }
        }
    }

    private void runConnection() {
        String name = "receiver";
        try {
            try {
                String deviceName = device.getName();
                if (deviceName != null && !deviceName.isEmpty()) {
                    name = deviceName;
                }
            } catch (SecurityException ignored) {
            }

            socket = device.createRfcommSocketToServiceRecord(Protocol.SERVICE_UUID);
            socket.connect();
            input = new DataInputStream(socket.getInputStream());
            output = new DataOutputStream(socket.getOutputStream());

            synchronized (this) {
                output.writeByte(Protocol.CMD_HELLO);
                output.writeInt(Protocol.VERSION);
                output.flush();
            }

            connected = true;
            senderRunning = true;
            lastReadMs = System.currentTimeMillis();
            senderThread = new Thread(this::senderLoop, "TouchBridge-BluetoothSender");
            senderThread.start();
            pingThread = new Thread(this::pingLoop, "TouchBridge-BluetoothKeepAlive");
            pingThread.start();
            listener.onConnected(name);

            while (running) {
                byte command = input.readByte();
                lastReadMs = System.currentTimeMillis();
                if (command == Protocol.CMD_WELCOME) {
                    int version = input.readInt();
                    int width = input.readInt();
                    int height = input.readInt();
                    String welcomeName = input.readUTF();
                    listener.onWelcome(version, width, height, welcomeName);
                } else if (command == Protocol.CMD_PONG) {
                    input.readLong();
                } else if (command == Protocol.CMD_CURSOR) {
                    float x = input.readFloat();
                    float y = input.readFloat();
                    listener.onCursor(x, y);
                } else if (command == Protocol.CMD_RESCUE_PIN) {
                    String pin = input.readUTF();
                    listener.onRescuePin(pin);
                } else if (command == Protocol.CMD_BATTERY) {
                    int percent = input.readInt();
                    int plugged = input.readInt();
                    int voltageMv = input.readInt();
                    long energyNwh = input.readLong();
                    listener.onBattery(percent, plugged, voltageMv, energyNwh);
                }
            }
        } catch (SecurityException error) {
            notifyError("Bluetooth permission is missing");
        } catch (IOException error) {
            if (running && !connected) {
                notifyError(error.getMessage() == null ? "Could not connect" : error.getMessage());
            }
        } finally {
            boolean wasConnected = connected;
            connected = false;
            running = false;
            senderRunning = false;
            closeQuietly(socket);
            socket = null;
            input = null;
            output = null;
            interruptSender();
            if (wasConnected) {
                notifyDisconnected("Connection closed");
            }
        }
    }

    /**
     * Keeps an idle link alive and detects half-dead RFCOMM sockets.
     * Android's BluetoothSocket has no read timeout, so a radio/doze drop can
     * leave readByte() blocked forever; we close the socket when no data
     * (including the pong) arrives for long enough.
     */
    private void pingLoop() {
        while (running && connected) {
            try {
                Thread.sleep(4000L);
            } catch (InterruptedException ignored) {
                Thread.currentThread().interrupt();
                break;
            }
            if (!running || !connected) {
                break;
            }
            long idle = System.currentTimeMillis() - lastReadMs;
            if (lastReadMs > 0 && idle > 20000L) {
                connectionLost(new IOException("Link timed out"));
                break;
            }
            sendPing();
        }
    }

    private void senderLoop() {
        try {
            while (senderRunning) {
                byte[] first = outbound.take();
                if (!senderRunning) {
                    break;
                }
                synchronized (this) {
                    if (output == null) {
                        break;
                    }
                    output.write(first);
                    List<byte[]> batch = new ArrayList<>(32);
                    outbound.drainTo(batch, 32);
                    for (byte[] command : batch) {
                        output.write(command);
                    }
                    output.flush();
                }
            }
        } catch (InterruptedException ignored) {
            Thread.currentThread().interrupt();
        } catch (IOException error) {
            if (senderRunning) {
                connectionLost(error);
            }
        }
    }

    private void connectionLost(IOException error) {
        if (!connected && !senderRunning) {
            return;
        }
        connected = false;
        running = false;
        senderRunning = false;
        closeQuietly(socket);
        socket = null;
        interruptSender();
        notifyDisconnected(error.getMessage() == null ? "Connection lost" : error.getMessage());
    }

    private void interruptSender() {
        Thread local = senderThread;
        senderThread = null;
        if (local != null) {
            local.interrupt();
        }
    }

    private synchronized void notifyError(String message) {
        if (notified) {
            return;
        }
        notified = true;
        listener.onError(message);
    }

    private synchronized void notifyDisconnected(String message) {
        if (notified) {
            return;
        }
        notified = true;
        listener.onDisconnected(message);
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
