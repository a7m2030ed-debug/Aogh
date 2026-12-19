#!/usr/bin/env python3
"""يجهّز صورة شاشة البداية (ملعب وجماهير ولاعبون) للآيفون والأندرويد.

المصدر splash-photo-source.jpg: صورة طولية بنسبة 9:16 تقريباً، بلا نصوص.
وُلّدت في Canva (التصميم DAHeKFPknRw): لاعبون بألوان المنتخب السعودي —
قمصان خضراء بياقة بيضاء — بلا شعار الاتحاد ولا شعارات الرعاة، ومُسحت
علامات الشركة المصنّعة عن الأحذية يدوياً.
التطبيق يملأ بها الشاشة كاملة (قصّ من الأطراف حسب طول الجهاز)، فلا حاجة
لنسخة لكل مقاس.

النواتج:
    الآيفون  Assets.xcassets/SplashPhoto.imageset/SplashPhoto.jpg
    أندرويد  drawable-nodpi/splash_photo.webp

يحتاج Pillow.
التشغيل:  python3 KoraTime/Tools/make_splash_photo.py
"""

import json
import os

from PIL import Image

HERE = os.path.dirname(os.path.abspath(__file__))
ROOT = os.path.normpath(os.path.join(HERE, "..", ".."))
SOURCE = os.path.join(HERE, "splash-photo-source.jpg")

# عرض يكفي أوضح شاشات الجوالات دون تضخيم حجم التطبيق
WIDTH = 1290


def main():
    photo = Image.open(SOURCE).convert("RGB")
    if photo.width > WIDTH:
        photo = photo.resize((WIDTH, round(photo.height * WIDTH / photo.width)), Image.LANCZOS)

    folder = os.path.join(ROOT, "KoraTime", "KoraTime", "Resources", "Assets.xcassets",
                          "SplashPhoto.imageset")
    os.makedirs(folder, exist_ok=True)
    ios = os.path.join(folder, "SplashPhoto.jpg")
    photo.save(ios, "JPEG", quality=82, optimize=True, progressive=True)
    with open(os.path.join(folder, "Contents.json"), "w", encoding="utf-8") as handle:
        json.dump({
            "images": [{"filename": "SplashPhoto.jpg", "idiom": "universal"}],
            "info": {"author": "xcode", "version": 1},
        }, handle, indent=2)
        handle.write("\n")
    print(f"  آيفون   SplashPhoto.jpg     {photo.width}×{photo.height}  {os.path.getsize(ios):>8} بايت")

    android = os.path.join(ROOT, "KoraTimeAndroid", "app", "src", "main", "res",
                           "drawable-nodpi", "splash_photo.webp")
    photo.save(android, "WEBP", quality=80, method=6)
    print(f"  أندرويد splash_photo.webp   {photo.width}×{photo.height}  {os.path.getsize(android):>8} بايت")


if __name__ == "__main__":
    main()
