package com.example.oxygen8bridge;

import android.content.Context;
import android.hardware.usb.UsbDeviceConnection;
import android.util.Log;

import java.io.BufferedReader;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.util.ArrayList;
import java.util.List;

public final class FirmwareLoader {
    private static final String TAG = "Oxygen8Firmware";

    private static final int REQ_TYPE_OUT_VENDOR_DEVICE = 0x40;
    private static final int RW_INTERNAL = 0xA0;
    private static final int RW_MEMORY = 0xA3;
    private static final int CPUCS_FX = 0x7F92;
    private static final int FX_INTERNAL_END = 0x1B40;
    private static final int TIMEOUT_MS = 10000;

    private FirmwareLoader() {}

    private static final class Segment {
        final int address;
        final byte[] data;

        Segment(int address, byte[] data) {
            this.address = address;
            this.data = data;
        }

        boolean isExternal() {
            return address > 0x1B3F ||
                    address + data.length > FX_INTERNAL_END;
        }
    }

    public static void load(Context context, UsbDeviceConnection connection)
            throws Exception {

        Log.i(TAG, "Starting two-stage EZ-USB FX firmware upload");

        // Stage 0: load the software loader using the hardware bootstrap.
        loadRam(context, connection, "MidiSportLoader.ihx", false);

        // Stage 1: load the actual Oxygen 8 firmware using that loader.
        loadRam(context, connection, "MidiSportKS.ihx", true);

        Log.i(TAG, "Firmware upload completed");
    }

    private static void loadRam(
            Context context,
            UsbDeviceConnection connection,
            String assetName,
            boolean secondStage
    ) throws Exception {

        List<Segment> segments = readIntelHex(context, assetName);

        if (!secondStage) {
            // Hardware first-stage loader: CPU must be stopped.
            setCpuRunning(connection, false);

            for (Segment segment : segments) {
                if (segment.isExternal()) {
                    throw new IllegalStateException(
                            assetName + " requires external RAM in stage 0");
                }
                writeMemory(connection, RW_INTERNAL, segment);
            }
        } else {
            // Software second-stage loader: write external RAM first.
            // The current KS image has no external-memory segments, but
            // preserve the exact fxload two-pass procedure.
            for (Segment segment : segments) {
                if (segment.isExternal()) {
                    writeMemory(connection, RW_MEMORY, segment);
                }
            }

            // Stop CPU before overwriting internal memory and reset vectors.
            setCpuRunning(connection, false);

            for (Segment segment : segments) {
                if (!segment.isExternal()) {
                    writeMemory(connection, RW_INTERNAL, segment);
                }
            }
        }

        // Execute the firmware just written.
        setCpuRunning(connection, true);
    }

    private static void setCpuRunning(
            UsbDeviceConnection connection,
            boolean running
    ) throws Exception {
        byte[] value = new byte[] { (byte) (running ? 0 : 1) };

        int result = connection.controlTransfer(
                REQ_TYPE_OUT_VENDOR_DEVICE,
                RW_INTERNAL,
                CPUCS_FX,
                0,
                value,
                1,
                TIMEOUT_MS
        );

        if (result != 1) {
            throw new Exception("Could not " +
                    (running ? "start" : "stop") +
                    " EZ-USB CPU; controlTransfer returned " + result);
        }
    }

    private static void writeMemory(
            UsbDeviceConnection connection,
            int request,
            Segment segment
    ) throws Exception {

        int result = connection.controlTransfer(
                REQ_TYPE_OUT_VENDOR_DEVICE,
                request,
                segment.address,
                0,
                segment.data,
                segment.data.length,
                TIMEOUT_MS
        );

        if (result != segment.data.length) {
            throw new Exception(String.format(
                    "Firmware write failed: request 0x%02X, address 0x%04X, " +
                    "expected %d bytes, got %d",
                    request, segment.address, segment.data.length, result));
        }
    }

    private static List<Segment> readIntelHex(
            Context context,
            String assetName
    ) throws Exception {

        List<Segment> segments = new ArrayList<>();

        try (InputStream input = context.getAssets().open(assetName);
             BufferedReader reader = new BufferedReader(
                     new InputStreamReader(input))) {

            String line;
            boolean eof = false;

            while ((line = reader.readLine()) != null) {
                line = line.trim();

                if (line.isEmpty() || line.startsWith("#")) {
                    continue;
                }

                if (!line.startsWith(":")) {
                    throw new Exception("Invalid Intel HEX line in " +
                            assetName + ": " + line);
                }

                byte[] record = decodeHex(line.substring(1));

                if (record.length < 5) {
                    throw new Exception("Intel HEX record too short");
                }

                int length = record[0] & 0xFF;
                int address = ((record[1] & 0xFF) << 8) |
                              (record[2] & 0xFF);
                int type = record[3] & 0xFF;

                if (record.length != length + 5) {
                    throw new Exception("Invalid Intel HEX record length");
                }

                int checksum = 0;
                for (byte b : record) {
                    checksum = (checksum + (b & 0xFF)) & 0xFF;
                }

                if (checksum != 0) {
                    throw new Exception(String.format(
                            "Intel HEX checksum error at 0x%04X", address));
                }

                if (type == 1) {
                    eof = true;
                    break;
                }

                if (type != 0) {
                    throw new Exception(
                            "Unsupported Intel HEX record type: " + type);
                }

                byte[] data = new byte[length];
                System.arraycopy(record, 4, data, 0, length);

                if (length > 0) {
                    segments.add(new Segment(address, data));
                }
            }

            if (!eof) {
                throw new Exception(
                        "Missing Intel HEX EOF record in " + assetName);
            }
        }

        if (segments.isEmpty()) {
            throw new Exception("No firmware data found in " + assetName);
        }

        Log.i(TAG, assetName + ": " + segments.size() +
                " data segments validated");

        return segments;
    }

    private static byte[] decodeHex(String value) throws Exception {
        if ((value.length() & 1) != 0) {
            throw new Exception("Odd-length Intel HEX data");
        }

        byte[] result = new byte[value.length() / 2];

        for (int i = 0; i < result.length; i++) {
            int high = Character.digit(value.charAt(i * 2), 16);
            int low = Character.digit(value.charAt(i * 2 + 1), 16);

            if (high < 0 || low < 0) {
                throw new Exception("Invalid hexadecimal character");
            }

            result[i] = (byte) ((high << 4) | low);
        }

        return result;
    }
}
