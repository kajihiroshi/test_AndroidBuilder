#!/usr/bin/env python3
"""Send an SMS from a USB-connected Android phone running the SendSms app.

The phone sends the message from its own SIM. Steps:
  1. On the phone: grant the SMS permission and tap "Start gateway".
  2. Connect the phone by USB with USB debugging on.
  3. Run this. It forwards the port with adb and opens a small window:
     type a number and a message, press Send.

adb is looked for on PATH, then at the Windows default
  D:\AndroidTools\Sdk\platform-tools\adb.exe
Override with:  python sendsms.py --adb "C:\path\to\adb.exe"
"""
import argparse
import json
import os
import shutil
import socket
import subprocess
import sys

HOST, PORT = "127.0.0.1", 8100


def find_adb(override: str | None) -> str | None:
    if override:
        return override if os.path.exists(override) else None
    onpath = shutil.which("adb")
    if onpath:
        return onpath
    default = r"D:\AndroidTools\Sdk\platform-tools\adb.exe"
    return default if os.path.exists(default) else None


def adb_forward(adb: str) -> str | None:
    try:
        subprocess.run([adb, "forward", f"tcp:{PORT}", f"tcp:{PORT}"],
                       check=True, capture_output=True, text=True)
        return None
    except subprocess.CalledProcessError as e:
        return (e.stderr or e.stdout or str(e)).strip()
    except OSError as e:
        return str(e)


def send(to: str, text: str) -> tuple[bool, str]:
    try:
        with socket.create_connection((HOST, PORT), timeout=30) as s:
            s.sendall((json.dumps({"to": to, "text": text}) + "\n").encode("utf-8"))
            reply = s.makefile("r", encoding="utf-8").readline()
        data = json.loads(reply)
        return bool(data.get("ok")), str(data.get("info", ""))
    except Exception as e:  # noqa: BLE001 - show any failure to the user
        return False, f"Could not reach the phone: {e}"


def run_gui(adb: str):
    import tkinter as tk
    from tkinter import ttk

    root = tk.Tk()
    root.title("SendSms")
    root.geometry("460x360")

    frm = ttk.Frame(root, padding=12)
    frm.pack(fill="both", expand=True)

    ttk.Label(frm, text="Phone number").pack(anchor="w")
    number = ttk.Entry(frm)
    number.pack(fill="x")

    ttk.Label(frm, text="Message").pack(anchor="w", pady=(8, 0))
    message = tk.Text(frm, height=6)
    message.pack(fill="both", expand=True)

    status = ttk.Label(frm, text="Ready.", foreground="gray")
    status.pack(anchor="w", pady=(8, 0))

    def do_send():
        to = number.get().strip()
        text = message.get("1.0", "end").rstrip("\n")
        if not to or not text:
            status.config(text="Enter a number and a message.", foreground="red")
            return
        status.config(text="Sending...", foreground="gray")
        root.update_idletasks()
        ok, info = send(to, text)
        status.config(text=("Sent: " if ok else "Failed: ") + info,
                      foreground=("green" if ok else "red"))

    ttk.Button(frm, text="Send", command=do_send).pack(anchor="e", pady=(8, 0))

    err = adb_forward(adb)
    if err:
        status.config(text=f"adb forward failed: {err}", foreground="red")

    root.mainloop()


def main() -> int:
    ap = argparse.ArgumentParser(description="Send an SMS via a USB-connected phone.")
    ap.add_argument("--adb", help="path to adb.exe")
    ap.add_argument("--to", help="phone number (command-line mode)")
    ap.add_argument("--text", help="message (command-line mode)")
    args = ap.parse_args()

    adb = find_adb(args.adb)
    if not adb:
        print("adb not found. Pass --adb C:\path\to\adb.exe", file=sys.stderr)
        return 1

    if args.to and args.text:
        err = adb_forward(adb)
        if err:
            print(f"adb forward failed: {err}", file=sys.stderr)
            return 1
        ok, info = send(args.to, args.text)
        print(("Sent: " if ok else "Failed: ") + info)
        return 0 if ok else 1

    run_gui(adb)
    return 0


if __name__ == "__main__":
    sys.exit(main())
