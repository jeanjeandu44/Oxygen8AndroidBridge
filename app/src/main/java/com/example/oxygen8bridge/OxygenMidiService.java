package com.example.oxygen8bridge;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.hardware.usb.*;
import android.media.midi.MidiDeviceService;
import android.media.midi.MidiReceiver;
import android.os.IBinder;
import android.util.Log;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.util.concurrent.atomic.AtomicBoolean;

public class OxygenMidiService extends MidiDeviceService {
    public static final String ACTION_START =
            "com.example.oxygen8bridge.START";

    private static final String TAG = "Oxygen8Bridge";

    private final AtomicBoolean running = new AtomicBoolean(false);
    private final Object usbLock = new Object();

    private UsbDeviceConnection connection;
    private UsbInterface usbInterface;
    private UsbEndpoint inputEndpoint;
    private UsbEndpoint outputEndpoint;
    private Thread reader;

    private final BroadcastReceiver usbReceiver = new BroadcastReceiver() {
        @Override
        public void onReceive(Context context, Intent intent) {
            if (UsbManager.ACTION_USB_DEVICE_DETACHED.equals(
                    intent.getAction())) {
                UsbDevice device = intent.getParcelableExtra(
                        UsbManager.EXTRA_DEVICE);

                if (device != null && device.getVendorId() == 0x0763) {
                    Log.i(TAG, "Oxygen 8 detached");
                    stopUsb();
                }
            }
        }
    };

    // Android applications send MIDI through this virtual input port.
    private final MidiReceiver usbInputReceiver = new MidiReceiver() {
        private int runningStatus;
        private int expectedLength;
        private int messageLength;
        private final byte[] message = new byte[3];
        private boolean inSysEx;

        @Override
        public synchronized void onSend(
                byte[] data, int offset, int count, long timestamp)
                throws IOException {

            int end = offset + count;

            for (int i = offset; i < end; i++) {
                int value = data[i] & 0xFF;

                // System real-time messages may appear between other bytes.
                if (value >= 0xF8) {
                    sendMidiMessage(new byte[] {(byte) value});
                    continue;
                }

                if (inSysEx) {
                    if (value == 0xF7) {
                        inSysEx = false;
                    }
                    continue;
                }

                if (value >= 0x80) {
                    if (value == 0xF0) {
                        // SysEx is intentionally not transmitted yet.
                        inSysEx = true;
                        runningStatus = 0;
                        messageLength = 0;
                        Log.w(TAG, "SysEx output is not implemented yet");
                        continue;
                    }

                    runningStatus = 0;
                    messageLength = 0;

                    if (value >= 0x80 && value <= 0xEF) {
                        runningStatus = value;
                        expectedLength =
                                ((value & 0xF0) == 0xC0 ||
                                 (value & 0xF0) == 0xD0) ? 2 : 3;
                    } else {
                        switch (value) {
                            case 0xF1:
                            case 0xF3:
                                expectedLength = 2;
                                break;
                            case 0xF2:
                                expectedLength = 3;
                                break;
                            case 0xF6:
                            case 0xF7:
                                sendMidiMessage(new byte[] {
                                        (byte) value
                                });
                                continue;
                            default:
                                continue;
                        }
                        message[0] = (byte) value;
                        messageLength = 1;
                        runningStatus = 0;
                    }

                    message[0] = (byte) value;
                    messageLength = 1;

                    if (expectedLength == 1) {
                        sendMidiMessage(new byte[] {(byte) value});
                        messageLength = 0;
                    }

                    continue;
                }

                // Data byte: restore MIDI running status if necessary.
                if (messageLength == 0) {
                    if (runningStatus == 0) {
                        continue;
                    }
                    message[0] = (byte) runningStatus;
                    messageLength = 1;
                    expectedLength =
                            ((runningStatus & 0xF0) == 0xC0 ||
                             (runningStatus & 0xF0) == 0xD0) ? 2 : 3;
                }

                if (messageLength < message.length) {
                    message[messageLength++] = (byte) value;
                }

                if (messageLength == expectedLength) {
                    byte[] complete = new byte[messageLength];
                    System.arraycopy(message, 0, complete, 0,
                            messageLength);
                    sendMidiMessage(complete);

                    messageLength = 0;

                    // Channel voice messages support running status.
                    if (runningStatus == 0) {
                        expectedLength = 0;
                    }
                }
            }
        }
    };

    @Override
    public void onCreate() {
        super.onCreate();

        IntentFilter filter = new IntentFilter(
                UsbManager.ACTION_USB_DEVICE_DETACHED);
        registerReceiver(usbReceiver, filter);
    }

    @Override
    public MidiReceiver[] onGetInputPortReceivers() {
        return new MidiReceiver[] { usbInputReceiver };
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        if (intent != null && ACTION_START.equals(intent.getAction())) {
            UsbDevice device = intent.getParcelableExtra(
                    UsbManager.EXTRA_DEVICE);

            if (device != null) {
                if (running.get()) {
                    stopUsb();
                }
                startUsb(device);
            }
        }
        return START_STICKY;
    }

    private void startUsb(UsbDevice device) {
        UsbManager manager = (UsbManager) getSystemService(USB_SERVICE);

        if (!manager.hasPermission(device)) {
            Log.e(TAG, "USB permission missing");
            return;
        }

        if (device.getVendorId() != 0x0763 ||
                device.getProductId() != 0x1015) {
            Log.e(TAG, "Expected firmware-loaded device 0763:1015");
            return;
        }

        if (device.getInterfaceCount() < 1) {
            Log.e(TAG, "No USB interface");
            return;
        }

        UsbInterface intf = device.getInterface(0);
        UsbEndpoint in = null;
        UsbEndpoint out = null;

        for (int i = 0; i < intf.getEndpointCount(); i++) {
            UsbEndpoint ep = intf.getEndpoint(i);

            if (ep.getAddress() == 0x81 &&
                    ep.getDirection() == UsbConstants.USB_DIR_IN &&
                    ep.getType() == UsbConstants.USB_ENDPOINT_XFER_INT) {
                in = ep;
            }

            if (ep.getAddress() == 0x02 &&
                    ep.getDirection() == UsbConstants.USB_DIR_OUT &&
                    ep.getType() == UsbConstants.USB_ENDPOINT_XFER_BULK) {
                out = ep;
            }
        }

        if (in == null || out == null) {
            Log.e(TAG, "Required USB MIDI endpoints not found");
            return;
        }

        UsbDeviceConnection conn = manager.openDevice(device);
        if (conn == null) {
            Log.e(TAG, "UsbManager.openDevice failed");
            return;
        }

        if (!conn.claimInterface(intf, true)) {
            Log.e(TAG, "Could not claim USB interface");
            conn.close();
            return;
        }

        synchronized (usbLock) {
            connection = conn;
            usbInterface = intf;
            inputEndpoint = in;
            outputEndpoint = out;
            running.set(true);
        }

        reader = new Thread(this::readLoop, "Oxygen8-USB-MIDI");
        reader.start();

        Log.i(TAG, "Connected: interrupt IN 0x81, bulk OUT 0x02");
    }

    private void readLoop() {
        UsbDeviceConnection conn;
        UsbEndpoint endpoint;

        synchronized (usbLock) {
            conn = connection;
            endpoint = inputEndpoint;
        }

        if (conn == null || endpoint == null) {
            return;
        }

        UsbRequest request = new UsbRequest();

        if (!request.initialize(conn, endpoint)) {
            Log.e(TAG, "UsbRequest.initialize failed");
            stopUsb();
            return;
        }

        try {
            while (running.get()) {
                ByteBuffer buffer = ByteBuffer.allocate(32);

                if (!request.queue(buffer)) {
                    Log.e(TAG, "UsbRequest.queue failed");
                    break;
                }

                UsbRequest completed = conn.requestWait();

                if (completed == null) {
                    if (running.get()) {
                        Log.w(TAG, "USB request returned null");
                    }
                    break;
                }

                buffer.flip();
                byte[] packet = new byte[buffer.remaining()];
                buffer.get(packet);

                decodeAndForward(packet);
            }
        } catch (Exception e) {
            if (running.get()) {
                Log.e(TAG, "USB input failed", e);
            }
        } finally {
            request.close();
            stopUsb(conn);
        }
    }

    // Midiman USB MIDI input: 3 MIDI bytes + one status/length byte.
    private void decodeAndForward(byte[] data) {
        MidiReceiver[] receivers = getOutputPortReceivers();

        Log.d(TAG, "USB packet received: " + toHex(data));
        Log.d(TAG, "Android MIDI receivers: " +
                (receivers == null ? "null" : receivers.length));

        if (receivers == null || receivers.length == 0) {
            return;
        }

        for (int i = 0; i + 3 < data.length; i += 4) {
            int length = data[i + 3] & 0x03;

            if (length < 1 || length > 3) {
                continue;
            }

            byte[] midi = new byte[length];
            System.arraycopy(data, i, midi, 0, length);

            for (MidiReceiver receiver : receivers) {
                if (receiver == null) {
                    continue;
                }

                try {
                    receiver.send(midi, 0, midi.length,
                            System.nanoTime() / 1000L);
                } catch (Exception e) {
                    Log.w(TAG, "MIDI receiver send failed", e);
                }
            }

            Log.d(TAG, "USB -> Android MIDI " + toHex(midi));
        }
    }

    // Midiman USB MIDI output: MIDI bytes 0..2, status/length in byte 3.
    private void sendMidiMessage(byte[] midi) throws IOException {
        if (midi.length < 1 || midi.length > 3) {
            throw new IOException("Unsupported MIDI message length");
        }

        byte[] packet = new byte[4];
        System.arraycopy(midi, 0, packet, 0, midi.length);

        int status = midi[0] & 0xFF;
        packet[3] = (byte) ((status & 0xF0) | midi.length);

        synchronized (usbLock) {
            if (!running.get() || connection == null ||
                    outputEndpoint == null) {
                throw new IOException("Oxygen 8 is not connected");
            }

            int result = connection.bulkTransfer(
                    outputEndpoint, packet, packet.length, 1000);

            if (result != packet.length) {
                throw new IOException(
                        "USB MIDI output failed; transferred " + result);
            }
        }

        Log.d(TAG, "Android -> USB MIDI " + toHex(midi));
    }

    private static String toHex(byte[] bytes) {
        StringBuilder result = new StringBuilder();

        for (byte b : bytes) {
            result.append(String.format("%02X ", b & 0xFF));
        }

        return result.toString().trim();
    }

    private void stopUsb() {
        stopUsb(null);
    }

    private void stopUsb(UsbDeviceConnection expectedConnection) {
        UsbDeviceConnection conn;
        UsbInterface intf;

        synchronized (usbLock) {
            // A reader from an old connection must not close a newer one.
            if (expectedConnection != null &&
                    connection != expectedConnection) {
                return;
            }

            running.set(false);

            conn = connection;
            intf = usbInterface;

            connection = null;
            usbInterface = null;
            inputEndpoint = null;
            outputEndpoint = null;
        }

        if (conn != null) {
            try {
                if (intf != null) {
                    conn.releaseInterface(intf);
                }
            } catch (Exception ignored) {}

            try {
                conn.close();
            } catch (Exception ignored) {}
        }

        Log.i(TAG, "USB connection stopped");
    }

    @Override
    public void onDestroy() {
        try {
            unregisterReceiver(usbReceiver);
        } catch (Exception ignored) {}

        stopUsb();

        if (reader != null) {
            reader.interrupt();
        }

        super.onDestroy();
    }
}
