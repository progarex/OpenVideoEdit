"""Inspect APK/AAB ELF headers for the 64-bit Android 16 KB static alignment checks."""

import argparse
import hashlib
import json
import struct
import zipfile
from pathlib import Path

PAGE = 16_384


def relro_safe(relro, loads):
    start = relro["address"]
    end = start + relro["memorySize"]
    protected_start = start // PAGE * PAGE
    protected_end = (end + PAGE - 1) // PAGE * PAGE
    # RELRO can include padding beyond its LOAD. No other writable bytes may share the protected pages.
    for load in loads:
        if not load["flags"] & 2:
            continue
        overlap_start = max(load["address"], protected_start)
        overlap_end = min(load["address"] + load["memorySize"], protected_end)
        if overlap_start < overlap_end and (overlap_start < start or overlap_end > end):
            return False
    return True


def inspect_elf(data):
    if data[:4] != b"\x7fELF" or data[4] not in (1, 2) or data[5] not in (1, 2):
        raise ValueError("Not a supported ELF binary")
    is_64 = data[4] == 2
    order = "<" if data[5] == 1 else ">"
    offset = struct.unpack_from(order + ("Q" if is_64 else "I"), data, 32 if is_64 else 28)[0]
    stride, count = struct.unpack_from(order + "HH", data, 54 if is_64 else 42)
    segments = []
    for index in range(count):
        values = struct.unpack_from(order + ("IIQQQQQQ" if is_64 else "IIIIIIII"), data, offset + stride * index)
        if is_64:
            kind, flags, file_offset, address, _, _, memory_size, alignment = values
        else:
            kind, file_offset, address, _, _, memory_size, flags, alignment = values
        segments.append({
            "type": kind, "flags": flags, "offset": file_offset,
            "address": address, "memorySize": memory_size, "alignment": alignment,
        })
    loads = [item for item in segments if item["type"] == 1]
    relros = [item for item in segments if item["type"] == 0x6474E552]
    load_ok = bool(loads) and all(
        item["alignment"] >= PAGE and (item["address"] - item["offset"]) % PAGE == 0
        for item in loads
    )
    relro_ok = all(relro_safe(relro, loads) for relro in relros)
    return {
        "bits": 64 if is_64 else 32,
        "loadAlignments": [item["alignment"] for item in loads],
        "load16KB": load_ok,
        "relro16KB": relro_ok,
        "required64BitChecksPass": load_ok and relro_ok if is_64 else None,
        "sha256": hashlib.sha256(data).hexdigest(),
    }


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--apk", required=True, type=Path)
    parser.add_argument("--aab", required=True, type=Path)
    parser.add_argument("--output", required=True, type=Path)
    args = parser.parse_args()
    entries = []
    with zipfile.ZipFile(args.apk) as apk, zipfile.ZipFile(args.aab) as aab:
        for name in sorted(apk.namelist()):
            if not name.startswith("lib/") or not name.endswith(".so"):
                continue
            data = apk.read(name)
            if data != aab.read("base/" + name):
                raise ValueError(f"Native APK and AAB payload differ: {name}")
            entry = {"path": name, **inspect_elf(data), "aabMatchesApk": True}
            entries.append(entry)
            print(name, entry["bits"], entry["loadAlignments"], "RELRO:", entry["relro16KB"])
    result = {
        "scope": "64-bit ELF LOAD/congruence/RELRO and identical APK/AAB native bytes; not a 16 KB runtime test",
        "libraries": entries,
        "all64BitChecksPass": all(entry["required64BitChecksPass"] for entry in entries if entry["bits"] == 64),
    }
    if not any(entry["bits"] == 64 for entry in entries):
        raise ValueError("Expected 64-bit native libraries were not found")
    args.output.parent.mkdir(parents=True, exist_ok=True)
    args.output.write_text(json.dumps(result, indent=2) + "\n", encoding="utf-8")
    if not result["all64BitChecksPass"]:
        raise SystemExit("64-bit native alignment failed; see report")
    print("All 64-bit static alignment checks passed. 32-bit entries are inventoried, not misclassified as 16 KB devices.")


if __name__ == "__main__":
    main()
