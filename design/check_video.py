"""Inspect the actual emulator capture, not a synthetic UI render.

Usage: python design/check_video.py build/voicespace-final-review.mp4
Requires the already-available OpenCV and Pillow packages.
"""
import json
import sys
from pathlib import Path

import cv2
from PIL import Image, ImageDraw


video = Path(sys.argv[1])
capture = cv2.VideoCapture(str(video))
fps = capture.get(cv2.CAP_PROP_FPS)
count = capture.get(cv2.CAP_PROP_FRAME_COUNT)
duration = count / fps
times = [0.0, 1.0, 2.0, 3.0, 5.0, min(8.0, duration - 0.2)]
sheet = Image.new("RGB", (240 * len(times), 564), "#151515")
draw = ImageDraw.Draw(sheet)
samples = []
for index, second in enumerate(times):
    capture.set(cv2.CAP_PROP_POS_MSEC, second * 1000)
    ok, frame = capture.read()
    if not ok:
        raise RuntimeError(f"Could not read frame at {second}s")
    image = Image.fromarray(cv2.cvtColor(frame, cv2.COLOR_BGR2RGB))
    image.thumbnail((240, 534))
    sheet.paste(image, (index * 240, 26))
    draw.text((index * 240 + 8, 7), f"{second:.1f}s", fill="#eeeeee")
    y = int(frame.shape[0] * 0.9)
    x = frame.shape[1] // 2
    samples.append({"second": second, "lower_center_rgb": frame[y, x, ::-1].tolist()})
capture.release()
output = video.with_name("aurora-contact-sheet.png")
sheet.save(output)
print(json.dumps({"file": str(video), "frames": int(count), "fps": round(fps, 2),
                  "duration_seconds": round(duration, 2), "contact_sheet": str(output),
                  "sampled_frames": samples}, indent=2))
