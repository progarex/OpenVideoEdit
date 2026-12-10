"""Capture an unretouched phone screenshot from the release running on an emulator."""

import argparse
import io
import os
import subprocess
from pathlib import Path

from PIL import Image


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--serial", required=True)
    parser.add_argument("--output", type=Path, required=True)
    parser.add_argument("--version", default="0.2.1")
    args = parser.parse_args()
    if not args.serial.startswith("emulator-"):
        raise SystemExit("Use an isolated emulator, not a user's physical device.")
    sdk = os.environ.get("ANDROID_HOME") or os.environ.get("ANDROID_SDK_ROOT")
    if not sdk:
        raise SystemExit("Set ANDROID_HOME to the existing SDK.")
    adb = str(Path(sdk) / "platform-tools" / "adb.exe")
    package = subprocess.check_output(
        [adb, "-s", args.serial, "shell", "dumpsys", "package", "org.libreframe.app"],
        text=True,
    )
    if f"versionName={args.version}\n" not in package or "DEBUGGABLE" in package:
        raise SystemExit(f"Expected the non-debuggable {args.version} release.")
    raw = subprocess.check_output([adb, "-s", args.serial, "exec-out", "screencap", "-p"])
    with Image.open(io.BytesIO(raw)) as image:
        if image.size != (1080, 1920):
            raise SystemExit(f"Expected 1080x1920 phone screenshot, got {image.size}.")
        args.output.parent.mkdir(parents=True, exist_ok=True)
        image.convert("RGB").save(args.output)
    print(f"Captured real release UI as 24-bit PNG: {args.output}")


if __name__ == "__main__":
    main()
