#!/usr/bin/env python3
"""يولّد أيقونات الآيفون والأندرويد من صورة الشعار الجاهزة logo-source.png.

الصورة الأصلية مربّع بزوايا مدوّرة وإطار رفيع، والنظامان يقصّان الأيقونة
بشكلهما الخاص، فنقصّ الإطار والزوايا أولاً ثم نولّد:

    الآيفون   AppIcon.png   1024×1024 بلا شفافية
    أندرويد   ic_launcher_foreground.png لكل كثافة (طبقة ١٠٨dp)
              play-store-icon.png  512×512

في الأندرويد الجزء الظاهر من الأيقونة التكيّفية هو الثلثان الأوسطان فقط،
فيوضع الشعار كاملاً في الوسط، والحواف المخفية تُملأ بنسخة مكبّرة ومموّهة منه
حتى لا يظهر فاصل عند حركة الأيقونة أو اختلاف شكل القصّ بين الأجهزة.

يحتاج Pillow:  pip install pillow
التشغيل:       python3 KoraTime/Tools/make_icons_from_logo.py
"""

import os

from PIL import Image, ImageFilter

HERE = os.path.dirname(os.path.abspath(__file__))
ROOT = os.path.normpath(os.path.join(HERE, "..", ".."))
SOURCE = os.path.join(HERE, "logo-source.png")

# الإطار الملوّن والزوايا المدوّرة في الصورة الأصلية (من أصل 1254px)
BORDER_FRACTION = 66 / 1254

# نسبة عرض الشعار إلى طبقة الأندرويد: الظاهر منها ٧٢ من ١٠٨ (٦٦٫٧٪)،
# ونكبّره قليلاً عن ذلك حتى لا تظهر حافة الشعار على جانبي القصّ.
ANDROID_FILL = 0.70

DENSITIES = {"mdpi": 108, "hdpi": 162, "xhdpi": 216, "xxhdpi": 324, "xxxhdpi": 432}


def cropped_logo():
    image = Image.open(SOURCE).convert("RGB")
    size = image.width
    inset = round(size * BORDER_FRACTION)
    return image.crop((inset, inset, size - inset, size - inset))


def android_layer(logo, size):
    # الحواف: الشعار نفسه مكبّراً ومموّهاً
    backdrop = logo.resize((size, size), Image.LANCZOS)
    backdrop = backdrop.filter(ImageFilter.GaussianBlur(radius=size / 18))
    inner = round(size * ANDROID_FILL)
    front = logo.resize((inner, inner), Image.LANCZOS)
    offset = (size - inner) // 2
    backdrop.paste(front, (offset, offset))
    return backdrop


def main():
    logo = cropped_logo()

    ios = os.path.join(ROOT, "KoraTime", "KoraTime", "Resources", "Assets.xcassets",
                       "AppIcon.appiconset", "AppIcon.png")
    logo.resize((1024, 1024), Image.LANCZOS).save(ios, optimize=True)
    print(f"  آيفون   1024px  {os.path.getsize(ios):>7} بايت")

    res = os.path.join(ROOT, "KoraTimeAndroid", "app", "src", "main", "res")
    for density, size in DENSITIES.items():
        destination = os.path.join(res, f"mipmap-{density}", "ic_launcher_foreground.png")
        android_layer(logo, size).save(destination, optimize=True)
        print(f"  {density:8} {size:>4}px  {os.path.getsize(destination):>7} بايت")

    play = os.path.join(ROOT, "KoraTimeAndroid", "app", "src", "main", "play-store-icon.png")
    logo.resize((512, 512), Image.LANCZOS).save(play, optimize=True)
    print(f"  متجر     512px  {os.path.getsize(play):>7} بايت")


if __name__ == "__main__":
    main()
