#!/usr/bin/env python3
"""Sinh icon app cho 4 nền tảng từ một ảnh gốc vuông 1024+ (nền tối, hình ở giữa).

    python3 native/tools/make_icons.py <anh_goc.png>

Ảnh gốc được lưu lại ở native/design/app_icon.png để lần sau sinh lại.
- Android + Wear OS: adaptive icon (nền màu + foreground PNG + lớp monochrome cho themed icon).
- iPhone + Apple Watch: AppIcon.appiconset một ảnh 1024 (Xcode tự sinh các cỡ).
"""
import json
import sys
from pathlib import Path

from PIL import Image

ROOT = Path(__file__).resolve().parents[1]
BG = (8, 11, 14)  # #080B0E, nền app
DENSITIES = {"mdpi": 1, "hdpi": 1.5, "xhdpi": 2, "xxhdpi": 3, "xxxhdpi": 4}


def subject(src: Image.Image) -> Image.Image:
    """Cắt phần hình (khác nền) và trả RGBA với alpha theo độ sáng so với nền."""
    rgb = src.convert("RGB")
    lum = rgb.convert("L")
    mask = lum.point(lambda v: 0 if v < 28 else min(255, (v - 28) * 6))
    box = mask.getbbox()
    out = rgb.copy()
    out.putalpha(mask)
    return out.crop(box)


def place(sub: Image.Image, canvas: int, frac: float, bg=None) -> Image.Image:
    """Đặt hình vào giữa canvas, cạnh dài chiếm `frac` canvas."""
    scale = canvas * frac / max(sub.size)
    size = (max(1, round(sub.width * scale)), max(1, round(sub.height * scale)))
    img = Image.new("RGBA", (canvas, canvas), (*bg, 255) if bg else (0, 0, 0, 0))
    s = sub.resize(size, Image.LANCZOS)
    img.alpha_composite(s, ((canvas - size[0]) // 2, (canvas - size[1]) // 2))
    return img


def android(sub: Image.Image, module: str) -> None:
    res = ROOT / module / "src/main/res"
    mono_src = Image.new("RGBA", sub.size, (255, 255, 255, 0))
    mono_src.putalpha(sub.getchannel("A"))
    for name, k in DENSITIES.items():
        d = res / f"mipmap-{name}"
        d.mkdir(parents=True, exist_ok=True)
        fg = round(108 * k)
        # Vùng an toàn adaptive icon là vòng tròn đường kính 66/108: hình chiếm 56% canvas.
        place(sub, fg, 0.56).save(d / "ic_launcher_foreground.png", optimize=True)
        place(mono_src, fg, 0.56).save(d / "ic_launcher_monochrome.png", optimize=True)
    any26 = res / "mipmap-anydpi-v26"
    any26.mkdir(parents=True, exist_ok=True)
    (any26 / "ic_launcher.xml").write_text(
        '<?xml version="1.0" encoding="utf-8"?>\n'
        '<adaptive-icon xmlns:android="http://schemas.android.com/apk/res/android">\n'
        '    <background android:drawable="@color/ic_launcher_background" />\n'
        '    <foreground android:drawable="@mipmap/ic_launcher_foreground" />\n'
        '    <monochrome android:drawable="@mipmap/ic_launcher_monochrome" />\n'
        '</adaptive-icon>\n',
        encoding="utf-8",
    )
    (res / "values/ic_launcher_background.xml").write_text(
        '<?xml version="1.0" encoding="utf-8"?>\n'
        '<resources>\n'
        '    <color name="ic_launcher_background">#%02X%02X%02X</color>\n'
        '</resources>\n' % BG,
        encoding="utf-8",
    )


def apple(sub: Image.Image, folder: str, platform: str, frac: float) -> None:
    d = ROOT / "ios" / folder / "Assets.xcassets"
    icon = d / "AppIcon.appiconset"
    icon.mkdir(parents=True, exist_ok=True)
    # App Store không nhận icon có kênh alpha: xuất RGB đặc.
    place(sub, 1024, frac, BG).convert("RGB").save(icon / "icon.png", optimize=True)
    info = {"author": "xcode", "version": 1}
    (d / "Contents.json").write_text(json.dumps({"info": info}, indent=2) + "\n")
    image = {"filename": "icon.png", "idiom": "universal", "platform": platform, "size": "1024x1024"}
    (icon / "Contents.json").write_text(json.dumps({"images": [image], "info": info}, indent=2) + "\n")


def main() -> None:
    src = Image.open(sys.argv[1])
    keep = ROOT / "design/app_icon.png"
    keep.parent.mkdir(parents=True, exist_ok=True)
    if Path(sys.argv[1]).resolve() != keep:
        src.convert("RGB").save(keep, optimize=True)
    sub = subject(src)
    android(sub, "androidApp")
    android(sub, "wearApp")
    apple(sub, "App", "ios", 0.78)
    # Icon đồng hồ bị cắt tròn: thu hình nhỏ hơn.
    apple(sub, "Watch", "watchos", 0.70)


if __name__ == "__main__":
    main()
