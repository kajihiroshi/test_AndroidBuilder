# SendSms PC helper

Type a phone number and a message on the PC; a USB-connected Android phone
(running the SendSms app) sends it as an SMS from its own SIM.

1. On the phone: open **SendSms**, grant the SMS permission, tap **Start gateway**.
2. Connect the phone by USB with USB debugging on.
3. On the PC:

   ```
   python sendsms.py
   ```

   It runs `adb forward tcp:8100 tcp:8100` for you and opens a small window with
   **Number**, **Message** and **Send**. (adb is found on PATH, or at
   `D:\AndroidTools\Sdk\platform-tools\adb.exe`, or pass `--adb <path>`.)

Command-line instead of the window:

```
python sendsms.py --to +15551234567 --text "hello from the PC"
```

The app listens only on `127.0.0.1` on the phone, reached through `adb forward`
over the USB cable. SMS are sent from the phone's SIM and your carrier's normal
charges apply.
