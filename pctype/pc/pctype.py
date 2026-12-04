#!/usr/bin/env python3
"""Send text from this PC to the PcType keyboard on an Android device over USB.

First forward the port (once per connection):
    adb forward tcp:8099 tcp:8099
Then on the phone pick PcType as the keyboard, focus a text field, and run:
    python pctype.py
Type lines here; each line (plus a newline) is typed at the cursor on the phone.
Ctrl-C to quit.
"""
import socket
import sys

HOST, PORT = "127.0.0.1", 8099


def main() -> int:
    try:
        sock = socket.create_connection((HOST, PORT), timeout=5)
    except OSError as e:
        print(f"Could not connect to {HOST}:{PORT}: {e}", file=sys.stderr)
        print("Did you run:  adb forward tcp:8099 tcp:8099  and pick PcType as the keyboard?",
              file=sys.stderr)
        return 1

    print("Connected. Type and press Enter; Ctrl-C to quit.")
    with sock:
        try:
            for line in sys.stdin:
                text = line.rstrip("\n")
                # 'T' = type text, 'N' = newline. UTF-8, newline-delimited.
                sock.sendall(("T" + text + "\n").encode("utf-8"))
                sock.sendall(b"N\n")
        except KeyboardInterrupt:
            pass
    return 0


if __name__ == "__main__":
    sys.exit(main())
