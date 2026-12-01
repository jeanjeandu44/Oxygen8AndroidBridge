package com.example.oxygen8bridge;

import android.app.Activity;
import android.app.PendingIntent;
import android.content.*;
import android.hardware.usb.*;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.widget.*;

import java.util.HashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicBoolean;

public class MainActivity extends Activity {

    private static final String ACTION_USB_PERMISSION =
            "com.example.oxygen8bridge.USB_PERMISSION";

    private static final int VID = 0x0763;
    private static final int PID_BOOTLOADER = 0x1014;
    private static final int PID_KEYBOARD = 0x1015;

    private UsbManager usbManager;
    private TextView status;

    private final Handler handler = new Handler(Looper.getMainLooper());
    private final ExecutorService executor =
            Executors.newSingleThreadExecutor();

    private final AtomicBoolean processing = new AtomicBoolean(false);

    private boolean permissionReceiverRegistered;
    private boolean deviceReceiverRegistered;

    private final BroadcastReceiver permissionReceiver =
            new BroadcastReceiver() {
        @Override
        public void onReceive(Context context, Intent intent) {
            if (!ACTION_USB_PERMISSION.equals(intent.getAction())) {
                return;
            }

            UsbDevice device = intent.getParcelableExtra(
                    UsbManager.EXTRA_DEVICE);

            boolean granted = intent.getBooleanExtra(
                    UsbManager.EXTRA_PERMISSION_GRANTED, false);

            if (granted && device != null) {
                processing.set(false);
                processDevice(device);
            } else {
                showStatus("USB permission denied. Please reconnect or retry.");
                processing.set(false);
            }
        }
    };

    private final BroadcastReceiver deviceReceiver =
            new BroadcastReceiver() {
        @Override
        public void onReceive(Context context, Intent intent) {
            String action = intent.getAction();

            if (UsbManager.ACTION_USB_DEVICE_ATTACHED.equals(action)) {
                UsbDevice device = intent.getParcelableExtra(
                        UsbManager.EXTRA_DEVICE);

                if (device != null && isOxygen(device)) {
                    showStatus("Oxygen 8 detected.");
                    processDevice(device);
                } else {
                    scanDevices();
                }
            }

            if (UsbManager.ACTION_USB_DEVICE_DETACHED.equals(action)) {
                UsbDevice device = intent.getParcelableExtra(
                        UsbManager.EXTRA_DEVICE);

                if (device != null && isOxygen(device)) {
                    showStatus("Oxygen 8 disconnected.");
                    processing.set(false);
                }
            }
        }
    };

    @Override
    public void onCreate(Bundle state) {
        super.onCreate(state);

        usbManager = (UsbManager) getSystemService(USB_SERVICE);

        LinearLayout layout = new LinearLayout(this);
        layout.setOrientation(LinearLayout.VERTICAL);
        layout.setPadding(32, 48, 32, 32);

        TextView title = new TextView(this);
        title.setText("M-Audio Oxygen 8 MIDI Bridge");
        title.setTextSize(22);
        layout.addView(title);

        status = new TextView(this);
        status.setTextSize(16);
        status.setPadding(0, 24, 0, 24);
        layout.addView(status);

        Button connect = new Button(this);
        connect.setText("Connect / Retry");
        connect.setOnClickListener(v -> {
            processing.set(false);
            scanDevices();
        });
        layout.addView(connect);

        Button stop = new Button(this);
        stop.setText("Stop MIDI bridge");
        stop.setOnClickListener(v -> {
            stopService(new Intent(this, OxygenMidiService.class));
            showStatus("MIDI bridge stopped.");
        });
        layout.addView(stop);

        TextView note = new TextView(this);
        note.setPadding(0, 24, 0, 0);
        note.setText(
                "Connect the Oxygen 8 by USB. Firmware upload and MIDI " +
                "connection are automatic after USB permission is granted."
        );
        layout.addView(note);

        setContentView(layout);

        IntentFilter permissionFilter =
                new IntentFilter(ACTION_USB_PERMISSION);
        registerReceiver(permissionReceiver, permissionFilter);
        permissionReceiverRegistered = true;

        IntentFilter deviceFilter = new IntentFilter();
        deviceFilter.addAction(UsbManager.ACTION_USB_DEVICE_ATTACHED);
        deviceFilter.addAction(UsbManager.ACTION_USB_DEVICE_DETACHED);
        registerReceiver(deviceReceiver, deviceFilter);
        deviceReceiverRegistered = true;

        showStatus("Looking for Oxygen 8...");
        scanDevices();
    }

    @Override
    protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        setIntent(intent);

        if (intent != null &&
                UsbManager.ACTION_USB_DEVICE_ATTACHED.equals(
                        intent.getAction())) {
            UsbDevice device = intent.getParcelableExtra(
                    UsbManager.EXTRA_DEVICE);

            if (device != null && isOxygen(device)) {
                processDevice(device);
            }
        }
    }

    private boolean isOxygen(UsbDevice device) {
        return device.getVendorId() == VID &&
                (device.getProductId() == PID_BOOTLOADER ||
                 device.getProductId() == PID_KEYBOARD);
    }

    private void scanDevices() {
        HashMap<String, UsbDevice> devices = usbManager.getDeviceList();

        for (UsbDevice device : devices.values()) {
            if (isOxygen(device)) {
                processDevice(device);
                return;
            }
        }

        showStatus("Oxygen 8 not found. Connect the keyboard by USB.");
    }

    private void processDevice(UsbDevice device) {
        if (!isOxygen(device)) {
            return;
        }

        if (!processing.compareAndSet(false, true)) {
            return;
        }

        if (!usbManager.hasPermission(device)) {
            requestUsbPermission(device);
            return;
        }

        executor.execute(() -> handleDevice(device));
    }

    private void requestUsbPermission(UsbDevice device) {
        showStatus("Requesting USB permission...");

        int flags = PendingIntent.FLAG_UPDATE_CURRENT;

        if (android.os.Build.VERSION.SDK_INT >= 23) {
            flags |= PendingIntent.FLAG_MUTABLE;
        }

        Intent permissionIntent = new Intent(ACTION_USB_PERMISSION);
        permissionIntent.setPackage(getPackageName());

        PendingIntent pendingIntent = PendingIntent.getBroadcast(
                this, 0, permissionIntent, flags);

        usbManager.requestPermission(device, pendingIntent);
    }

    private void handleDevice(UsbDevice device) {
        try {
            if (device.getProductId() == PID_BOOTLOADER) {
                showStatus("Bootloader detected. Uploading firmware...");

                UsbDeviceConnection connection =
                        usbManager.openDevice(device);

                if (connection == null) {
                    throw new Exception("Could not open USB device");
                }

                try {
                    FirmwareLoader.load(this, connection);
                } finally {
                    connection.close();
                }

                showStatus("Firmware uploaded. Waiting for keyboard...");
                waitForKeyboard();
                return;
            }

            if (device.getProductId() == PID_KEYBOARD) {
                startMidiService(device);
            }

        } catch (Exception e) {
            android.util.Log.e("Oxygen8Bridge",
                    "Connection failed", e);

            showStatus("Error: " + e.getMessage());
            processing.set(false);
        }
    }

    private void waitForKeyboard() {
        long deadline = System.currentTimeMillis() + 15000;

        while (System.currentTimeMillis() < deadline) {
            UsbDevice keyboard = findKeyboard();

            if (keyboard != null) {
                handler.post(() -> {
                    if (usbManager.hasPermission(keyboard)) {
                        executor.execute(() -> handleDevice(keyboard));
                    } else {
                        processing.set(false);
                        processDevice(keyboard);
                    }
                });
                return;
            }

            try {
                Thread.sleep(300);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                break;
            }
        }

        showStatus("Keyboard did not reappear. Unplug and reconnect, then retry.");
        processing.set(false);
    }

    private UsbDevice findKeyboard() {
        for (UsbDevice device : usbManager.getDeviceList().values()) {
            if (device.getVendorId() == VID &&
                    device.getProductId() == PID_KEYBOARD) {
                return device;
            }
        }
        return null;
    }

    private void startMidiService(UsbDevice device) {
        Intent service = new Intent(this, OxygenMidiService.class);
        service.setAction(OxygenMidiService.ACTION_START);
        service.putExtra(UsbManager.EXTRA_DEVICE, device);

        startService(service);

        showStatus(
                "Oxygen 8 connected. MIDI input and output are ready."
        );

        processing.set(false);
    }

    private void showStatus(String message) {
        handler.post(() -> {
            if (status != null) {
                status.setText(message);
            }
        });
    }

    @Override
    protected void onDestroy() {
        if (permissionReceiverRegistered) {
            unregisterReceiver(permissionReceiver);
        }

        if (deviceReceiverRegistered) {
            unregisterReceiver(deviceReceiver);
        }

        executor.shutdownNow();
        super.onDestroy();
    }
}
