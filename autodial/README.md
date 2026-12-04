# AutoDial

Schedule a task for a date and time:

- **Call + play clip** — at the set time the app dials the number and plays a recording, then hangs up.
- **Send message** — at the set time the app sends the text to the number as an SMS.

It also keeps a small **audio library**: record clips with the microphone, or import audio files
from the device.

## How it works

- Tasks are stored in `schedules.json` and fired by an exact `AlarmManager` alarm. A short
  foreground service (`TaskService`) carries each one out. Pending tasks are re-armed after a reboot.
- **Message**: sent with `SmsManager` (multipart); the send result is recorded on the task.
- **Call**: placed with `ACTION_CALL`, the clip is played, then the call is ended
  (`input keyevent ENDCALL` via root on the emulator, or `TelecomManager.endCall()`).
- Recordings are `MediaRecorder` AAC/`.m4a` files in the app's private folder; imports are copied in.

## Honest limitation of the call feature

Stock Android gives an app **no way to inject audio into a cellular call's uplink** (what the other
person hears) and **no reliable signal that the remote party answered**. So this build plays the clip
**on the device** after a fixed "wait before playing" delay — it is a scheduler/automation
demonstration, not a true IVR. A real auto-dialer that plays audio to the callee and detects the
answer needs **SIP/VoIP** (where the app owns the audio path) or an external telephony gateway.

Also note: rooted emulators (LDPlayer/BlueStacks) have no cellular radio, so real calls/SMS only
happen on a real device with a SIM — on the emulator the scheduler, recording library, and playback
still work as a demo.

## Using it

1. Install the APK, grant the permissions (phone, SMS, microphone, notifications) and, on Android 12+,
   allow **Alarms & reminders**.
2. **Recordings** tab: record a clip or import an audio file.
3. **Schedule** tab → **+**: pick Call or Message, set the date and time, enter the number, choose a
   recording (Call) or type the text (Message), and **Schedule**.
4. The task fires at its time; its row shows the result (Done / Failed / Missed).
