#!/usr/bin/env python3
"""يبني app/src/main/assets/satellite_db.json من قواعد الأكواد المفتوحة.

بوابة الرخص (التفاصيل في NOTICE.md):
  * Flipper-IRDB: لا يدخل إلا ملف أضيف لأول مرة بعد commit الترخيص CC0 (2319685) وليس نسخة
    من محتوى أقدم، لأن README المشروع يستثني ما قبله صراحة. لذلك IR_Plus وCSV لا يدخلان.
  * irdb: لا يدخل إلا مع --accept-irdb-terms بعد أن ينفذ صاحب التطبيق شرط الإبلاغ.
  * lirc-remotes: بلا ملف رخصة، فيستخدم للتحقق فقط (--verify) ولا يكتب منه شيء.

كل القيم الناتجة NEC 32 بت، البت الأعلى أولا. لا يُخمَّن اسم أي زر.
"""
import argparse
import collections
import csv
import json
import os
import re
import subprocess
import sys
import xml.etree.ElementTree as ET

CC0_COMMIT = "2319685f2cbf0cd3f809609622cade14d24fb819"
SAT_DIRS = ("DVB-T", "TV_Tuner", "Cable_Boxes")
# باقي الأقسام المرخصة تستخدم لتكميل ترتيب أوامر MENU فقط (بوزن أقل)؛ أجهزتها لا تدخل القاعدة.
IRDB_TYPES = re.compile(r"\b(sat|satellite|satelite|dvb|dvb-?[st]2?|stb\w*|set top box|sat receiver)\b", re.I)
IRDB_NOT = re.compile(r"radio|dvd", re.I)


def rev8(b):
    return int(f"{b:08b}"[::-1], 2)


def pack(b):
    return "0x" + "".join(f"{x:02X}" for x in b)


def valid(b):
    return len(b) == 4 and b[2] ^ b[3] == 0xFF


def decode_nec_raw(us):
    """يفك أول إطار NEC من توقيتات خام، أو None."""
    if len(us) < 67 or not (7500 < us[0] < 10500 and 3700 < us[1] < 5300):
        return None
    out = 0
    for i in range(32):
        mark, space = us[2 + 2 * i], us[3 + 2 * i]
        if not 300 < mark < 900:
            return None
        if 300 < space < 900:
            bit = 0
        elif 1250 < space < 2100:
            bit = 1
        else:
            return None
        out = out << 1 | bit
    b = list(out.to_bytes(4, "big"))
    return b if valid(b) else None


def parse_flipper(text, irplus=False):
    """يرجع [(الاسم, قيمة أو None لو غير NEC)].

    ملفات IR_Plus المحولة بايتاتها معكوسة الموضع لكن بتاتها MSB. باقي الملفات LSB-first.
    """
    out = []
    for blk in re.split(r"(?m)^name:", text)[1:]:
        name = blk.split("\n", 1)[0].strip()
        kv = dict(re.findall(r"(?m)^(\w+):[ \t]*(.*?)\s*$", blk))
        b = None
        try:
            if kv.get("type") == "raw":
                b = decode_nec_raw([int(x) for x in kv["data"].split()])
            elif kv.get("protocol") in ("NEC", "NECext"):
                a = [int(x, 16) for x in kv["address"].split()]
                c = [int(x, 16) for x in kv["command"].split()]
                if irplus:
                    b = [a[1], a[0], c[1], c[0]]
                elif kv["protocol"] == "NEC":
                    b = [rev8(a[0]), rev8(a[0]) ^ 255, rev8(c[0]), rev8(c[0]) ^ 255]
                else:
                    b = [rev8(a[0]), rev8(a[1]), rev8(c[0]), rev8(c[1])]
        except (KeyError, ValueError, IndexError):
            b = None
        out.append((name, pack(b) if b and valid(b) else None))
    return out


def parse_irdb(path):
    out = []
    with open(path, errors="replace", newline="") as f:
        for row in csv.DictReader(f):
            try:
                if row["protocol"].upper() not in ("NEC", "NEC1", "NEC2"):
                    continue
                d, s, fn = int(row["device"]), int(row["subdevice"]), int(row["function"])
            except (KeyError, TypeError, ValueError, AttributeError):
                continue
            if not (0 <= d < 256 and -1 <= s < 256 and 0 <= fn < 256):
                continue
            b = [rev8(d), rev8(d) ^ 255 if s < 0 else rev8(s), rev8(fn), rev8(fn) ^ 255]
            out.append((row["functionname"].strip(), pack(b)))
    return out


def git(repo, *args):
    return subprocess.run(["git", "-C", repo, *args], check=True, capture_output=True, text=True).stdout


def cc0_files(repo):
    """ملفات HEAD التي أضيفت بعد commit الترخيص وليست نقلا لمحتوى أقدم."""
    old_blobs = {l.split()[2] for l in git(repo, "ls-tree", "-r", CC0_COMMIT).splitlines()}
    old_paths = {l.split("\t")[1] for l in git(repo, "ls-tree", "-r", CC0_COMMIT).splitlines()}
    out = []
    for l in git(repo, "-c", "core.quotePath=false", "ls-tree", "-r", "HEAD").splitlines():
        meta, path = l.split("\t")
        if path.endswith(".ir") and meta.split()[2] not in old_blobs and path not in old_paths:
            out.append(path)
    return sorted(out)


def slug(s):
    return re.sub(r"[^a-z0-9]+", "_", s.lower()).strip("_")


def is_menu(label):
    return re.sub(r"[^a-z]", "", label.lower()) in ("menu", "keymenu")


def make_remote(rid, brand, model, source, license_, rows):
    codes, seen = [], set()
    for label, code in rows:
        if code and (label, code) not in seen:
            seen.add((label, code))
            codes.append({"label": label, "nec32_msb": code})
    return {"id": rid, "brand": brand, "model": model, "source": source, "license": license_,
            "confidence_for_source_device": "من المصدر", "confidence_for_matrix": "ضعيف",
            "frequency": 38000, "codes": codes}


def dedupe(remotes):
    seen, out = set(), []
    for r in remotes:
        key = frozenset(c["nec32_msb"] for c in r["codes"])
        if key and key not in seen:
            seen.add(key)
            out.append(r)
    return out


def verify(flipper, lirc):
    """يتحقق من تصحيح IR_Plus بمقارنته بـ LIRC لنفس الجهاز."""
    xml = ET.parse(os.path.join(lirc, "starsat/120.xml")).getroot()
    pre = int(xml.find("remote/lircdata").get("pre_data"))
    ref = {f"0x{pre:04X}{int(c.get('codeno'), 16):04X}" for c in xml.iter("code")}
    p = os.path.join(flipper, "_Converted_/IR_Plus/S/STARSAT/120.ir")
    got = {c for _, c in parse_flipper(open(p).read(), irplus=True) if c}
    power = dict((n, c) for n, c in parse_flipper(open(p).read(), irplus=True)).get("POWER")
    print(f"verify Starsat 120: {len(got & ref)}/{len(got)} من أكواد IR_Plus المصححة موجودة في LIRC، POWER={power}")
    if power != "0x020250AF" or not got <= ref:
        sys.exit("فشل التحقق من تصحيح IR_Plus")


def main():
    ap = argparse.ArgumentParser()
    ap.add_argument("--flipper", required=True, help="نسخة Flipper-IRDB بتاريخ كامل")
    ap.add_argument("--irdb")
    ap.add_argument("--accept-irdb-terms", action="store_true",
                    help="بعد فتح issue في probonopd/irdb كما تشترط رخصته")
    ap.add_argument("--lirc")
    ap.add_argument("--verify", action="store_true")
    ap.add_argument("--out", required=True)
    a = ap.parse_args()

    if a.verify:
        verify(a.flipper, a.lirc)

    remotes, rank, skipped = [], collections.Counter(), []
    head = git(a.flipper, "rev-parse", "HEAD").strip()
    base = f"https://github.com/Lucaslhm/Flipper-IRDB/blob/{head}/"
    for path in cc0_files(a.flipper):
        top = path.split("/")[0]
        rows = parse_flipper(open(os.path.join(a.flipper, path), errors="replace").read())
        weight = 100 if top in SAT_DIRS else 1
        for code in {c for n, c in rows if c and is_menu(n)}:
            rank["0x" + code[6:8]] += weight
        if top in SAT_DIRS:
            parts = path[:-3].split("/")
            r = make_remote("flipper_" + slug("_".join(parts[1:])), parts[1].replace("_", " "),
                            parts[-1].replace("_", " "), base + path.replace(" ", "%20"), "CC0-1.0", rows)
            (remotes if r["codes"] else skipped).append(r)
    sources = [{"name": "Flipper-IRDB", "url": "https://github.com/Lucaslhm/Flipper-IRDB",
                "commit": head, "license": "CC0-1.0 (ملفات ما بعد 2319685 فقط)"}]

    if a.irdb and a.accept_irdb_terms:
        ih = git(a.irdb, "rev-parse", "HEAD").strip()
        root = os.path.join(a.irdb, "codes")
        for d, _, files in sorted(os.walk(root)):
            rel = os.path.relpath(d, root).split(os.sep)
            kind = re.sub(r"_", " ", rel[-1])
            if len(rel) != 2 or not IRDB_TYPES.search(kind) or IRDB_NOT.search(kind):
                continue
            for f in sorted(files):
                rows = parse_irdb(os.path.join(d, f)) if f.endswith(".csv") else []
                for code in {c for n, c in rows if is_menu(n)}:
                    rank["0x" + code[6:8]] += 100
                src = f"https://github.com/probonopd/irdb/blob/{ih}/codes/{'/'.join(rel)}/{f}".replace(" ", "%20")
                r = make_remote("irdb_" + slug(" ".join(rel) + " " + f[:-4]), rel[0], f"{rel[1]} {f[:-4]}",
                                src, "irdb", rows)
                (remotes if r["codes"] else skipped).append(r)
        sources.append({"name": "irdb", "url": "https://github.com/probonopd/irdb", "commit": ih,
                        "license": "irdb License"})

    remotes = dedupe(remotes)
    doc = {"schema_version": 1, "sources": sources,
           "menu_command_rank": [c for c, _ in sorted(rank.items(), key=lambda x: (-x[1], x[0]))],
           "remotes": remotes}
    with open(a.out, "w", encoding="utf-8") as f:
        json.dump(doc, f, ensure_ascii=False, indent=1)
        f.write("\n")
    print(f"أجهزة: {len(remotes)}، أكواد: {sum(len(r['codes']) for r in remotes)}، "
          f"أوامر MENU مرتبة: {len(rank)}، ملفات بلا أكواد NEC: {[r['id'] for r in skipped]}")


if __name__ == "__main__":
    main()
