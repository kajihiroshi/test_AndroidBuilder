# PcPanel

A native Win32 (C++) control panel for the Android tools in this repo. It drives
`adb`, so no network setup beyond the USB cable is needed.

## Build

Needs a C++ compiler and CMake. With Visual Studio installed:

```
cmake -S pcpanel -B pcpanel/build
cmake --build pcpanel/build --config Release
```

The program is `pcpanel/build/Release/pcpanel.exe`. (CI also builds it and
uploads `pcpanel-exe`.)

## Use

1. Set the **adb path** (defaults to `D:\AndroidTools\Sdk\platform-tools\adb.exe`,
   or `adb` if that isn't there) and press **Refresh devices**. Pick your device.
2. **Send SMS** tab: number + message + Send. Needs the **SendSms** app on the
   phone with its gateway started.
3. **Type text** tab: text + Send types it at the cursor on the phone. Needs the
   **PcType** keyboard active on the phone.
4. **adb shell** tab: run any adb command (bare text runs as `adb shell <text>`)
   and see the output.

PcPanel runs `adb forward` itself for the SMS and Type tabs; those talk to the
apps' loopback gateways over the USB cable.
