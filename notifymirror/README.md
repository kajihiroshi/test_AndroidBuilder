# NotifyMirror

Mirror phone notifications to a USB-connected PC and show them in a list.

- **app/** — Android app. A `NotificationListenerService` reads notifications
  (after you turn on **Notification access**) and sends each one over a loopback
  socket on port 8101.
- **pc/** — `notifyview`, a native Win32 (C++) program with a ListView
  (Time / App / Title / Text).

## Use

1. Install the app, open it, tap **Turn on Notification access** and enable
   NotifyMirror.
2. Connect the phone by USB with USB debugging on.
3. On the PC, build/get `notifyview.exe` (CI uploads `notifyview-exe`), run it,
   set the adb path if needed, and press **Connect**. It runs
   `adb forward tcp:8101 tcp:8101` for you.

Notifications appear in the list as they arrive; recent ones are also shown in
the phone app. The app listens only on `127.0.0.1`, reached through the USB
`adb forward`.

## Build the PC program

```
cmake -S notifymirror/pc -B notifymirror/pc/build
cmake --build notifymirror/pc/build --config Release
```
