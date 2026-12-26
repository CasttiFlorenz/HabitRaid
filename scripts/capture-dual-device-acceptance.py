"""Install #343 APKs and capture both emulators at explicit manual checkpoints."""
import argparse
import os
from pathlib import Path
import re
import shutil
import subprocess

ROOT = Path(__file__).resolve().parents[1]
OUT = ROOT / "artifacts/dual-device-acceptance"
ADB = os.environ.get("ADB") or shutil.which("adb") or str(Path.home() / "AppData/Local/Android/Sdk/platform-tools/adb.exe")


def adb(serial, *args):
    return subprocess.check_output([ADB, "-s", serial, *args], timeout=90)


def main():
    p = argparse.ArgumentParser(description=__doc__)
    p.add_argument("command", choices=["install", "open", "capture"])
    p.add_argument("--difficulty", choices=["normal", "hard"], default="normal")
    p.add_argument("--label", default="checkpoint")
    p.add_argument("--serials", nargs=2, metavar=("A", "B"))
    args = p.parse_args()
    assert re.fullmatch(r"[a-zA-Z0-9_-]+", args.label), "Use a short checkpoint name"
    lines = subprocess.check_output([ADB, "devices"], timeout=15).decode().splitlines()[1:]
    devices = sorted(line.split()[0] for line in lines if len(line.split()) >= 2 and line.split()[1] == "device" and line.startswith("emulator-"))
    serials = args.serials or devices
    assert len(serials) == 2 and len(set(serials)) == 2 and all(s in devices for s in serials), "Start two emulators first; use --serials A B if more than two are connected"
    target = OUT / args.difficulty
    target.mkdir(parents=True, exist_ok=True)
    app = "com.habitraid.app.dual343." + args.difficulty
    if args.command == "install":
        for serial in serials:
            assert adb(serial, "shell", "getprop", "sys.boot_completed").strip() == b"1", "Wait until both emulators finish booting"
            for difficulty in ("normal", "hard"):
                print(adb(serial, "install", "-r", str(OUT / (difficulty + ".apk"))).decode().strip())
            adb(serial, "shell", "am", "start", "-W", "-n", app + "/com.habitraid.app.MainActivity")
    elif args.command == "open":
        for serial in serials:
            adb(serial, "shell", "am", "start", "-W", "-n", app + "/com.habitraid.app.MainActivity")
    elif args.command == "capture":
        directory = target / "screenshots"
        directory.mkdir(exist_ok=True)
        for actor, serial in zip(("A", "B"), serials):
            file = directory / (args.label + "-" + actor + ".png")
            assert not file.exists(), "Existing screenshot preserved; choose another label"
            file.write_bytes(adb(serial, "exec-out", "screencap", "-p"))
            print(str(file))
    print("A=" + serials[0] + "; B=" + serials[1])


if __name__ == "__main__":
    main()
