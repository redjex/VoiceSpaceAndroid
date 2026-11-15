"""Reproduce the workspace's text contrast audit using WCAG sRGB luminance."""

PAIRS = [
    ("Primary text", "151619", "FFFFFF"),
    ("Secondary text", "656970", "FFFFFF"),
    ("Model setup detail", "656970", "F4F4F2"),
    ("Recording status", "AD342D", "FFFFFF"),
    ("Primary button", "FFFFFF", "151619"),
]


def luminance(color):
    channels = [int(color[i:i + 2], 16) / 255 for i in (0, 2, 4)]
    linear = [v / 12.92 if v <= 0.04045 else ((v + 0.055) / 1.055) ** 2.4
              for v in channels]
    return sum(weight * value for weight, value in zip((0.2126, 0.7152, 0.0722), linear))


if __name__ == "__main__":
    for name, foreground, background in PAIRS:
        values = sorted((luminance(foreground), luminance(background)))
        ratio = (values[1] + 0.05) / (values[0] + 0.05)
        print(f"{name}: {ratio:.2f}:1 — {'PASS' if ratio >= 4.5 else 'FAIL'}")
        assert ratio >= 4.5, name
