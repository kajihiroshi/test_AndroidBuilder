# NetCap

Capture the packets a rooted Android emulator sends and receives — for **all processes** or
for **one process you pick** — and save them as a standard `.pcap` file you can open in Wireshark.

## How it works

- The app starts a root helper (`su` + `app_process`, no native code). The helper opens an
  `AF_PACKET`/`SOCK_RAW` socket — the same mechanism `tcpdump` uses — and writes a libpcap file
  (Ethernet link type) to `/sdcard/Download/NetCap/`.
- **All processes**: every frame on the interface is written.
- **One process**: a frame is kept only when its TCP/UDP endpoints match a socket the process
  currently owns. The helper re-reads the process's sockets (`/proc/net/*` ↔ `/proc/<pid>/fd`)
  twice a second, so connections opened during the capture are picked up too.

No `tcpdump` binary and no NDK are required — everything is in the APK.

## Using it

1. Enable root in the emulator and install the APK (`netcap-debug-apk`). Allow the root prompt.
2. Pick an **interface** (or *All*), and a **packet size** (full packets, or headers-only to keep
   files small).
3. Choose **All processes** or tap a process in the list (processes with open sockets are shown
   first, with a connection count).
4. **Start capture** → **Stop capture**. The `.pcap` path is shown when you stop.
5. Copy it to the PC and open it in Wireshark:

   ```
   adb pull /sdcard/Download/NetCap/<file>.pcap
   ```

## Notes and limits

- Per-process filtering is by the process's **TCP/UDP** endpoints. Non-TCP/UDP traffic (e.g. ICMP)
  is attributed to a process only in *All processes* mode.
- Binding to a single interface needs Android 12+ (API 31). On older versions the capture falls
  back to *all interfaces*; the status line says which mode is in effect.
- The packets are read at the link layer, so TLS payloads are encrypted, exactly as on the wire.
- Capture stops automatically if free space drops below 32 MB.

This is for emulators/devices you own and control, for your own debugging.
