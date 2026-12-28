#!/usr/bin/env python3
"""يبني app/src/main/assets/device_library.json: ريموتات كل أنواع الأجهزة من Flipper-IRDB.

نفس بوابة الرخص في build_db.py: ملفات CC0 المضافة بعد commit الترخيص فقط. الأقسام التي قد يسبب
تشغيلها من بعيد خطرًا (دفايات، مدافئ، روافع مرضى) مستبعدة عمدًا.

  python3 build_library.py --flipper <نسخة بتاريخ كامل> --out ../app/src/main/assets/device_library.json
"""
import argparse
import json
import os
import re

from build_db import cc0_files, git

KINDS = {
    "TVs": "TV", "Monitors": "TV", "Touchscreen_Displays": "TV", "Digital_Signs": "TV",
    "DVB-T": "RECEIVER", "TV_Tuner": "RECEIVER", "Cable_Boxes": "RECEIVER",
    "ACs": "AC", "Air_Purifiers": "FAN", "Fans": "FAN", "Humidifiers": "FAN",
    "Projectors": "PROJECTOR",
    "Audio_and_Video_Receivers": "SOUND", "SoundBars": "SOUND", "Speakers": "SOUND", "CD_Players": "SOUND",
    "MiniDisc": "SOUND", "Head_Units": "SOUND", "Car_Multimedia": "SOUND",
    "Streaming_Devices": "STREAMING", "Multimedia": "STREAMING", "Blu-Ray": "STREAMING", "DVD_Players": "STREAMING",
    "VCR": "STREAMING", "Consoles": "STREAMING",
    "LED_Lighting": "LIGHT",
    "Vacuum_Cleaners": "OTHER", "Converters": "OTHER", "KVMs": "OTHER", "Clocks": "OTHER", "Picture_Frames": "OTHER",
    "Whiteboards": "OTHER", "Videoconferencing": "OTHER", "Computers": "OTHER",
}


def pretty(s):
    return re.sub(r"\s+", " ", s.replace("_", " ")).strip()


def clean(text):
    """يحذف التعليقات والمسافات، ويبقي الصيغة كما يقرؤها مستورد التطبيق."""
    out = []
    for line in text.replace("\r", "").split("\n"):
        line = line.strip()
        if line and not line.startswith("#") and not line.startswith("duty_cycle:"):
            out.append(line)
    return "\n".join(out) + "\n"


def entry(path, text, base):
    parts = path[:-3].split("/")
    kind = KINDS.get(parts[0])
    if kind is None:
        return None
    name = pretty(parts[-1])
    brand = pretty(parts[1]) if len(parts) > 2 else name.split(" ")[0]
    if brand.lower().replace(" ", "") in ("unknown", "brandunknown", "unknownbrand"):
        brand = "Other"
    # اسم الملف غالبًا "ماركة موديل".
    model = re.sub(rf"^{re.escape(brand)}[ -]*", "", name, flags=re.I) or name
    return {"kind": kind, "brand": brand, "model": model, "source": base + path.replace(" ", "%20"), "ir": clean(text)}


def main():
    ap = argparse.ArgumentParser()
    ap.add_argument("--flipper", required=True)
    ap.add_argument("--out", required=True)
    a = ap.parse_args()
    head = git(a.flipper, "rev-parse", "HEAD").strip()
    base = f"https://github.com/Lucaslhm/Flipper-IRDB/blob/{head}/"
    seen, out, left = set(), [], []
    for path in cc0_files(a.flipper):
        with open(os.path.join(a.flipper, path), errors="replace") as f:
            e = entry(path, f.read(), base)
        if e is None:
            left.append(path)
        elif e["ir"].startswith("Filetype: IR") and "\nname:" in e["ir"] and e["ir"] not in seen:
            seen.add(e["ir"])
            out.append(e)
    out.sort(key=lambda e: (e["kind"], e["brand"].lower(), e["model"].lower()))
    with open(a.out, "w", encoding="utf-8") as f:
        json.dump({"version": 1, "license": "CC0-1.0", "remotes": out}, f, ensure_ascii=False, separators=(",", ":"))
        f.write("\n")
    print(f"ريموتات: {len(out)}، مستبعد: {len(left)}")
    for p in left:
        print("  -", p)


if __name__ == "__main__":
    main()
