# ScreenMirror

Mirror a rooted Android device's screen to a USB-connected PC, and control the device from the PC
(mouse → tap/swipe, keyboard → text and keys).

- **Android** (`screenmirror-debug-apk`): a foreground service that captures the screen and applies
  the PC's input.
- **PC** (`mirrorview-exe`): a Win32 window that shows the screen and sends control events.

## How it works

- The Android service binds a loopback socket on port **8102**; the PC reaches it over USB with
  `adb forward`.
- **Screen**: the service takes a screenshot with root `screencap -p` (PNG) in a loop and sends each
  frame length-prefixed. `mirrorview` decodes the PNG with WIC and blits it with GDI.
- **Control**: `mirrorview` sends one text command per line — `t x y` (tap), `s x1 y1 x2 y2 ms`
  (swipe), `k code` (key), `x text` (type) — and the service runs the matching root `input` command.

No external libraries: the app is plain Android + root; the viewer is Win32 + Winsock + WIC + GDI.

## Design note (why not H.264 like scrcpy)

`scrcpy` streams H.264 video using hidden `SurfaceControl`/`MediaCodec` APIs that vary a lot across
Android versions. To stay self-contained and version-proof, ScreenMirror sends **PNG frames from
`screencap`** instead. That is simpler and robust, but the frame rate is modest (a few to ~8 fps,
depending on screen resolution and the USB/loopback speed) and there is no audio. For a
high-frame-rate, low-latency experience, use `scrcpy`; this is the "build it ourselves, root +
`adb`" version.

## Using it

1. Enable root in the emulator/device and install the APK. Allow the root prompt.
2. Open ScreenMirror and tap **Start mirroring**.
3. On the PC:

   ```
   adb forward tcp:8102 tcp:8102
   mirrorview.exe
   ```

   (adb is in `D:\AndroidTools\Sdk\platform-tools`.) Click **Connect**. The screen appears; click and
   drag to control, scroll to swipe, type to send text, and use the Back / Home / Recents buttons.

For devices/emulators you own and control, for your own use.
