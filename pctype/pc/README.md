# PcType PC helper

Type on the PC, have it appear at the cursor on the Android device over USB.

1. Install the PcType app on the device and enable it as a keyboard
   (the app screen has buttons for both steps).
2. Focus a text field on the device and choose **PcType** as the keyboard.
3. On the PC (adb is in `D:\AndroidTools\Sdk\platform-tools`):

   ```
   adb forward tcp:8099 tcp:8099
   python pctype.py
   ```

4. Type lines in the terminal. Each line appears at the cursor on the device.

The app listens only on `127.0.0.1` on the device, reachable through `adb forward`
over the USB cable — nothing on the network can reach it.
