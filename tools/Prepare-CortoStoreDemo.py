"""Create original, local-only demo media and Studio drafts for an isolated emulator."""

import argparse
import json
import math
import subprocess
from pathlib import Path

from PIL import Image, ImageDraw


def create_video(encoder, destination, coastal):
    width, height, fps = 1280, 720, 30
    sky = Image.new("RGB", (width, height))
    pixels = sky.load()
    top, bottom = ((24, 62, 95), (123, 205, 206)) if coastal else ((48, 37, 83), (252, 154, 111))
    for y in range(height):
        ratio = y / height
        color = tuple(round(a + (b - a) * ratio) for a, b in zip(top, bottom))
        for x in range(width):
            pixels[x, y] = color
    command = [
        encoder, "-hide_banner", "-loglevel", "error", "-y",
        "-f", "rawvideo", "-pixel_format", "rgb24", "-video_size", f"{width}x{height}",
        "-framerate", str(fps), "-i", "-", "-f", "lavfi", "-i",
        f"sine=frequency={440 if coastal else 330}:sample_rate=48000:duration=6",
        "-c:v", "libx264", "-profile:v", "baseline", "-pix_fmt", "yuv420p",
        "-crf", "18", "-c:a", "aac", "-b:a", "128k", "-af", "volume=0.15",
        "-t", "6", "-movflags", "+faststart", str(destination),
    ]
    process = subprocess.Popen(command, stdin=subprocess.PIPE)
    try:
        for frame in range(fps * 6):
            image = sky.copy()
            draw = ImageDraw.Draw(image)
            drift = frame / 3
            sun_x = 920 - drift / 2
            draw.ellipse((sun_x - 76, 110, sun_x + 76, 262), fill=(255, 215, 136))
            draw.polygon(
                [(-100, 520), (245 - drift, 265), (520 - drift, 500), (780, 345), (1380, 550), (1380, 720), (-100, 720)],
                fill=(51, 101, 116) if coastal else (117, 82, 124),
            )
            draw.polygon(
                [(-100, 620), (120, 420), (450 + drift, 650), (845 + drift, 400), (1380, 630), (1380, 720), (-100, 720)],
                fill=(33, 75, 96) if coastal else (66, 54, 100),
            )
            draw.rectangle((0, 580, width, height), fill=(31, 99, 122) if coastal else (53, 63, 107))
            for index in range(7):
                y = 602 + index * 17
                shift = math.sin(frame / 18 + index) * 45
                draw.line((480 + shift - index * 24, y, 805 + shift + index * 34, y), fill=(144, 211, 205) if coastal else (203, 151, 149), width=3)
            process.stdin.write(image.tobytes())
    finally:
        process.stdin.close()
    if process.wait() != 0:
        raise RuntimeError(f"Encoding failed: {destination}")


def clip(identifier, filename, start):
    return {
        "id": identifier,
        "media": {
            "uri": f"file:///data/user/0/org.libreframe.app/files/store-demo/{filename}",
            "displayName": filename,
            "durationUs": 6_000_000,
            "width": 1280,
            "height": 720,
            "frameRate": 30.0,
            "hasVideo": True,
            "hasAudio": True,
            "mimeType": "video/mp4",
        },
        "startInTimelineUs": start,
        "sourceInUs": 1_000_000,
        "sourceOutUs": 5_000_000,
        "label": "Coastal colours" if "coast" in filename else "Sunset mountains",
    }


def create_project(identifier, name, aspect, first, title, timestamp):
    a = clip("scene-a", first, 0)
    b = clip("scene-b", "coast.mp4" if first == "sunset.mp4" else "sunset.mp4", 4_000_000)
    return {
        "id": identifier,
        "name": name,
        "schemaVersion": 3,
        "aspectRatio": aspect,
        "createdAtMs": timestamp,
        "updatedAtMs": timestamp,
        "tracks": [
            {"id": "main", "type": "VIDEO", "zIndex": 0, "name": "Main", "clips": [a, b]},
            {
                "id": "titles", "type": "TEXT", "zIndex": 200, "name": "Text 1",
                "clips": [{
                    "id": "title", "startInTimelineUs": 0, "sourceInUs": 0, "sourceOutUs": 8_000_000,
                    "label": title,
                    "transform": {"y": 0.05},
                    "text": {
                        "text": title, "font": "SANS", "sizeFraction": 0.09,
                        "bold": True, "colorArgb": -7210, "shadow": True,
                    },
                }],
            },
        ],
        "transitions": [{
            "id": "seam-a-b", "leftClipId": "scene-a", "rightClipId": "scene-b",
            "type": "CROSS_DISSOLVE", "durationUs": 600_000,
        }],
    }


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--ffmpeg", required=True, type=Path)
    parser.add_argument("--output", required=True, type=Path)
    args = parser.parse_args()
    args.output.mkdir(parents=True, exist_ok=True)
    for name, coastal in [("sunset.mp4", False), ("coast.mp4", True)]:
        create_video(str(args.ffmpeg), args.output / name, coastal)
    for index, (name, aspect, first, title) in enumerate([
        ("Sunset story", "R16_9", "sunset.mp4", "A LITTLE ESCAPE"),
        ("Coastal colours", "R16_9", "coast.mp4", "FIND YOUR HORIZON"),
        ("Weekend reel", "R9_16", "sunset.mp4", "TAKE IT SLOW"),
        ("A fresh perspective", "R1_1", "coast.mp4", "MAKE IT YOURS"),
    ]):
        identifier = f"store-demo-{index + 1}"
        project = create_project(identifier, name, aspect, first, title, 1_796_212_800_000 - index * 86_400_000)
        folder = args.output / identifier
        folder.mkdir(exist_ok=True)
        (folder / "draft.json").write_text(json.dumps(project, indent=2), encoding="utf-8")
    print(f"Created original procedural footage and four demo drafts in {args.output}")
    print("These are screenshot fixtures, not a bundled stock library. Seed only an isolated emulator.")


if __name__ == "__main__":
    main()
