# Oxygen 8 Android MIDI Bridge (prototype)

This Android Studio project is a prototype for the original M-Audio Oxygen 8 using firmware-loaded USB ID `0763:1015`.

## What it does
- Finds USB VID/PID `0763:1015`.
- Requests USB Host permission from Android.
- Claims interface 0 using Android's `UsbManager` / `UsbDeviceConnection`.
- Reads interrupt IN endpoint `0x81` using `UsbRequest`.
- Decodes the M-Audio Midiman four-byte packet format.
- Publishes decoded MIDI bytes through an Android `MidiDeviceService` virtual MIDI output port.

The Midiman packet format is taken from Linux `sound/usb/midi.c`: each 4-byte packet contains MIDI data in bytes 0–2; byte 3's low two bits encode MIDI message length. The input endpoint and one input/one output port are specified for VID/PID 0763:1015 in Linux `sound/usb/quirks-table.h`.

## Important limitations
- This is source code, not a prebuilt or device-tested APK.
- It does NOT upload firmware. The keyboard must already be in `0763:1015` state. Its firmware is volatile and must be uploaded again after a power cycle.
- Initial prototype handles MIDI input only. The virtual MIDI service advertises an output port for other apps to receive events; it does not yet forward MIDI output back to the keyboard.
- Some Android versions may impose background-service restrictions or vendor-specific USB behavior. Test on the target phone.
- If no MIDI device appears in MidiScope, check Android logs (`Oxygen8Bridge`) and the Android MIDI device list.

## Build
Open this folder in Android Studio (recent version), let Gradle sync, then Build > Build Bundle(s) / APK(s) > Build APK(s). Minimum Android API is 23 (Android 6.0), because `MidiDeviceService` was introduced in API 23.

## Test
1. Connect the already firmware-loaded Oxygen 8.
2. Open this app and tap **Connect Oxygen 8**.
3. Grant USB permission.
4. Open MidiScope and look for **M-Audio Oxygen 8 (USB bridge)**.
5. Press keys. Logcat tag: `Oxygen8Bridge`.

## Sources
- Android USB Host API: https://developer.android.com/develop/connectivity/usb/host
- Android UsbDeviceConnection: https://developer.android.com/reference/android/hardware/usb/UsbDeviceConnection
- Android MidiDeviceService: https://developer.android.com/reference/android/media/midi/MidiDeviceService
- Linux Midiman input packet parser: https://github.com/torvalds/linux/blob/master/sound/usb/midi.c
- Linux VID/PID quirk: https://github.com/torvalds/linux/blob/master/sound/usb/quirks-table.h
