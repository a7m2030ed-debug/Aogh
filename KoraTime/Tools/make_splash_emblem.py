#!/usr/bin/env python3
"""يولّد شعار شاشة البداية (الكرة المصنوعة من صور الملاعب) للآيفون والأندرويد.

المصدر emblem-source.png: الكرة في وسط صورة بخلفية سوداء. نقصّها دائرةً
شفّافة الحواف ونطوّرها:
    - تظليل كروي خفيف (ضوء من أعلى اليسار وظلّ عند الحافة) فتبدو كرة لا قرصاً
    - حلقة خضراء بلون التطبيق بدل الإطار الرمادي
    - توهّج أخضر ناعم حول الكرة

النواتج:
    الآيفون  Assets.xcassets/SplashEmblem.imageset  (230pt، بتوهّج)
    أندرويد  drawable-nodpi/splash_emblem.webp       (شاشة البداية داخل التطبيق)
             drawable-nodpi/splash_icon.webp         (شاشة النظام في أندرويد 12+:
                                                      الكرة داخل دائرة ثلثي الطبقة)

يحتاج Pillow و numpy.
التشغيل:  python3 KoraTime/Tools/make_splash_emblem.py
"""

import json
import os

import numpy as np
from PIL import Image, ImageDraw, ImageFilter

HERE = os.path.dirname(os.path.abspath(__file__))
ROOT = os.path.normpath(os.path.join(HERE, "..", ".."))
SOURCE = os.path.join(HERE, "emblem-source.png")

ACCENT = (0, 214, 143)
WORK = 2048          # الرسم بمقاس كبير ثم التصغير لحواف ناعمة

# نسبة قطر الكرة إلى الصورة: في نسخة التوهّج يحتاج التوهّج هامشاً،
# وفي أيقونة النظام يقصّ أندرويد دائرة قطرها ثلثا الطبقة (192 من 288dp).
BALL_WITH_GLOW = 0.80
BALL_SYSTEM_ICON = 0.64


def find_ball(image):
    """مربّع الكرة داخل الصورة: كل ما ليس أسود تقريباً."""
    pixels = np.asarray(image.convert("RGB")).astype(int)
    ys, xs = np.nonzero(pixels.sum(axis=2) > 45)
    cx, cy = (xs.min() + xs.max()) / 2, (ys.min() + ys.max()) / 2
    radius = max(xs.max() - xs.min(), ys.max() - ys.min()) / 2
    return cx, cy, radius


def circle_mask(size, diameter, feather=0):
    mask = Image.new("L", (size, size), 0)
    offset = (size - diameter) / 2
    ImageDraw.Draw(mask).ellipse(
        (offset, offset, offset + diameter, offset + diameter), fill=255
    )
    return mask.filter(ImageFilter.GaussianBlur(feather)) if feather else mask


def shaded_ball(source, diameter):
    """الكرة مقصوصة ومظلَّلة، على لوحة مربّعة بقطرها."""
    cx, cy, radius = find_ball(source)
    # نقصّ داخل الإطار الرمادي الأصلي بقليل؛ الحلقة الخضراء تحلّ محلّه
    inner = radius - 7
    ball = source.convert("RGB").crop(
        (cx - inner, cy - inner, cx + inner, cy + inner)
    ).resize((diameter, diameter), Image.LANCZOS)

    pixels = np.asarray(ball).astype(np.float32) / 255.0
    yy, xx = np.mgrid[0:diameter, 0:diameter].astype(np.float32)
    centre = (diameter - 1) / 2
    distance = np.sqrt((xx - centre) ** 2 + (yy - centre) ** 2) / (diameter / 2)

    # ظلّ نحو الحافة: الوسط كما هو والطرف أغمق بنحو الثلث
    shade = 1.0 - 0.34 * np.clip(distance, 0, 1) ** 2.6
    # لمعة من أعلى اليسار
    light_distance = np.sqrt((xx - diameter * 0.33) ** 2 + (yy - diameter * 0.28) ** 2)
    light_distance /= diameter * 0.55
    highlight = 0.16 * np.clip(1.0 - light_distance, 0, 1) ** 2

    lit = pixels * shade[..., None] + highlight[..., None]
    lit = np.clip(lit, 0, 1)
    return Image.fromarray((lit * 255).astype(np.uint8), "RGB")


def emblem(source, canvas, ball_fraction, glow):
    diameter = round(canvas * ball_fraction)
    offset = (canvas - diameter) // 2
    result = Image.new("RGBA", (canvas, canvas), (0, 0, 0, 0))

    if glow:
        halo = Image.new("RGBA", (canvas, canvas), ACCENT + (0,))
        halo_mask = circle_mask(canvas, round(diameter * 1.04), feather=canvas * 0.035)
        halo.putalpha(halo_mask.point(lambda value: round(value * 0.55)))
        result = Image.alpha_composite(result, halo)

    ball = shaded_ball(source, diameter).convert("RGBA")
    ball.putalpha(circle_mask(diameter, diameter))
    layer = Image.new("RGBA", (canvas, canvas), (0, 0, 0, 0))
    layer.paste(ball, (offset, offset), ball)
    result = Image.alpha_composite(result, layer)

    # الحلقة: خضراء بلون التطبيق، وخيط داكن رفيع في داخلها يفصلها عن الصور
    ring = Image.new("RGBA", (canvas, canvas), (0, 0, 0, 0))
    draw = ImageDraw.Draw(ring)
    width = max(2, round(diameter * 0.018))
    draw.ellipse(
        (offset, offset, offset + diameter, offset + diameter),
        outline=ACCENT + (255,), width=width,
    )
    draw.ellipse(
        (offset + width, offset + width, offset + diameter - width, offset + diameter - width),
        outline=(2, 20, 14, 200), width=max(1, width // 3),
    )
    return Image.alpha_composite(result, ring)


def save_ios(image):
    folder = os.path.join(ROOT, "KoraTime", "KoraTime", "Resources", "Assets.xcassets",
                          "SplashEmblem.imageset")
    os.makedirs(folder, exist_ok=True)
    images = []
    for scale in (2, 3):
        name = f"SplashEmblem@{scale}x.png"
        image.resize((230 * scale, 230 * scale), Image.LANCZOS).save(
            os.path.join(folder, name), optimize=True
        )
        images.append({"filename": name, "idiom": "universal", "scale": f"{scale}x"})
        print(f"  آيفون   {name:22} {os.path.getsize(os.path.join(folder, name)):>8} بايت")
    images.insert(0, {"idiom": "universal", "scale": "1x"})
    with open(os.path.join(folder, "Contents.json"), "w", encoding="utf-8") as handle:
        json.dump({"images": images, "info": {"author": "xcode", "version": 1}}, handle, indent=2)
        handle.write("\n")


def save_android(image, name, size):
    folder = os.path.join(ROOT, "KoraTimeAndroid", "app", "src", "main", "res", "drawable-nodpi")
    os.makedirs(folder, exist_ok=True)
    destination = os.path.join(folder, name)
    image.resize((size, size), Image.LANCZOS).save(destination, "WEBP", quality=88, method=6)
    print(f"  أندرويد {name:22} {os.path.getsize(destination):>8} بايت")


def main():
    source = Image.open(SOURCE)
    with_glow = emblem(source, WORK, BALL_WITH_GLOW, glow=True)
    save_ios(with_glow)
    # 230dp على أعلى كثافة (4x)
    save_android(with_glow, "splash_emblem.webp", 920)
    # طبقة 288dp على كثافة 3x؛ يكبّرها النظام قليلاً في الأجهزة الأعلى
    save_android(emblem(source, WORK, BALL_SYSTEM_ICON, glow=False), "splash_icon.webp", 864)


if __name__ == "__main__":
    main()
