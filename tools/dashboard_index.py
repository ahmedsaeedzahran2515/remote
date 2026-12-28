#!/usr/bin/env python3
"""يكتب server/public/app-index.json: نصوص التطبيق وأسماء ريموتات مكتبته، لتعديلها أو إخفائها من لوحة التحكم.

  python3 tools/dashboard_index.py          يحدّث الملف
  python3 tools/dashboard_index.py --check  يفشل لو الملف أقدم من التطبيق (يعمل في CI)
"""
import json
import os
import re
import sys
import xml.etree.ElementTree as ET

ROOT = os.path.join(os.path.dirname(os.path.abspath(__file__)), "..")
OUT = os.path.join(ROOT, "server/public/app-index.json")
# خارج شاشات التطبيق (أيقونة، widget، زرار سريع) النظام يقرأ النص الأصلي، فتعديله من اللوحة لا يظهر.
SYSTEM = {"app_name", "tile_label"}


def strings(folder):
    root = ET.parse(os.path.join(ROOT, f"app/src/main/res/{folder}/strings.xml")).getroot()
    return {s.get("name"): unescape("".join(s.itertext())) for s in root.iter("string")}


def unescape(s):
    return re.sub(r"\\(.)", lambda m: {"n": "\n", "t": "\t"}.get(m[1], m[1]), s.strip())


def java_hash(s):
    units = s.encode("utf-16-be")
    h = 0
    for i in range(0, len(units), 2):
        h = (31 * h + (units[i] << 8 | units[i + 1])) & 0xFFFFFFFF
    return h


def build():
    ar, en = strings("values"), strings("values-en")
    with open(os.path.join(ROOT, "app/src/main/assets/device_library.json"), encoding="utf-8") as f:
        remotes = json.load(f)["remotes"]
    index = {
        "strings": {k: [ar[k], en[k]] for k in ar if k in en and k not in SYSTEM},
        "library": [["lib_%08x" % java_hash(r["kind"] + r["brand"] + r["model"]), r["kind"], r["brand"], r["model"]] for r in remotes],
    }
    return json.dumps(index, ensure_ascii=False, separators=(",", ":")).replace('],"', '],\n"').replace("],[", "],\n[") + "\n"


if __name__ == "__main__":
    text = build()
    if "--check" in sys.argv:
        with open(OUT, encoding="utf-8") as f:
            if f.read() != text:
                sys.exit("server/public/app-index.json قديم. شغّل: python3 tools/dashboard_index.py")
    else:
        with open(OUT, "w", encoding="utf-8") as f:
            f.write(text)
