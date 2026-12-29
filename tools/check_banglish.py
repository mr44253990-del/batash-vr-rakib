#!/usr/bin/env python3
# -*- coding: utf-8 -*-
"""
check_banglish.py — বাতাস VR QA (Team G)

app/src/main-এর .kt ও .xml file scan করে Banglish (Roman হরফে বাংলা) শব্দ ধরে।
UI-র সব লেখা বাংলা হরফে (অথবা English toggle-এ English) হতে হবে; Banglish চলবে না।

কী scan হয়:
  - .kt : string literal ("..." ও \"\"\"...\"\"\") এবং comment (// ও /* */)।
          Code identifier (variable/function/package নাম) scan হয় না — তাই
          package নাম "batashvr" বা variable নামে false positive আসে না।
          String template ${...} / $name অংশ বাদ দেওয়া হয়।
  - .xml: text node, attribute value এবং XML comment।
          Tag/attribute-এর নাম scan হয় না।

দুই স্তর:
  - ERROR : নিশ্চিত Banglish শব্দ (shuru, bondho, korun, batas, ekhon, ...)।
            একটাও পেলে exit code 1।
  - WARN  : সন্দেহজনক কিন্তু English/নাম হিসেবেও চলতে পারে (jan, din, mon, ...)।
            শুধু WARN থাকলে exit code 0; --strict দিলে WARN-এও exit code 1।

English technical/UI শব্দ (VR, FPS, IPD, FOV, cinema, settings, video, photo,
SBS, gamepad, headset, distortion, preset নাম, Rakib Friend Group ইত্যাদি)
allowlist-এ আছে / তালিকাতেই নেই, তাই false positive কম।

ব্যবহার:
  python3 tools/check_banglish.py            # repo root ধরে app/src/main scan
  python3 tools/check_banglish.py --strict   # WARN-এও fail
  python3 tools/check_banglish.py <path>     # নির্দিষ্ট folder/file scan
  python3 tools/check_banglish.py --self-test

Exit code: 0 = পরিষ্কার (বা শুধু WARN, --strict ছাড়া), 1 = Banglish পাওয়া গেছে,
           2 = scan করার জায়গা পাওয়া যায়নি / ভুল ব্যবহার।
"""

import argparse
import re
import sys
from pathlib import Path

# ---------------------------------------------------------------------------
# শব্দতালিকা
# ---------------------------------------------------------------------------

# নিশ্চিত Banglish — English UI লেখায় এগুলো আসার কথা নয়।
ERROR_WORDS = {
    # ক্রিয়া / নির্দেশ (imperative ও সাধারণ রূপ, বানান-ভিন্নতাসহ)
    "shuru", "suru", "bondho", "bondo", "khelun", "khelen", "khelo", "khela",
    "dekhun", "dekhen", "dekho", "dekhano", "korun", "koren", "koro", "kora",
    "asun", "ashun", "ashen", "asho", "aso", "bosun", "boshen", "bosho",
    "cholun", "cholen", "cholo", "chalun", "chalan", "thamun", "thamen",
    "shunun", "shunen", "shuno", "bolun", "bolen", "bolo", "likhun", "likhen",
    "porun", "poren", "khulun", "khulen", "kholo", "firun", "firen", "firo",
    "thakun", "thaken", "thako", "rakhun", "rakhen", "rakho", "janun",
    "janen", "jano", "parben", "parbe", "parun", "lagbe", "hobe", "hoba",
    "hocche", "hochhe", "hoyechhe", "hoyechhe", "hoye", "chilo", "chhilo",
    "ache", "achhe", "thakbe", "chai", "chao", "dorkar", "proyojon",
    "ghumao", "khao", "jao", "dao", "nao", "bhalobasha", "valobasha",
    # বিশেষ্য
    "batas", "batash", "ghori", "chobi", "chhobi", "chhobita", "bondhu",
    "bondhura", "bari", "basa", "ghor", "rasta", "shohor", "sohor", "desh",
    "manush", "chele", "meye", "baba", "bhai", "bhaiya", "apa", "dada",
    "nani", "dadu", "khabar", "pani", "bhat", "machh", "mangsho",
    "akash", "brishti", "bristi", "chand", "surjo", "phool", "gach",
    "gachh", "pakhi", "kukur", "biral", "somoy", "shomoy", "raat", "rat",
    "shokal", "sokal", "bikal", "bikel", "dupur", "bochor", "bachor",
    "soptaho", "saptaho", "ghonta", "shoptaho", "gaan", "somossa", "shomossha",
    "subidha", "osubidha", "subidha", "matha", "chokh", "kaan", "haat",
    "paa", "shorir", "sorir", "moner", "hasi", "kanna", "khela", "bazar",
    "dokaan", "dokan", "schooler", "nogor", "shohore", "bari",
    # বিশেষণ / ক্রিয়াবিশেষণ / সর্বনাম / অব্যয়
    "bhalo", "valo", "kharap", "boro", "chhoto", "choto", "notun", "purono",
    "sundor", "shundor", "ekhon", "akhon", "tokhon", "kokhon", "kothay",
    "kothai", "kotha", "kemne", "kivabe", "kibhabe", "keno", "amar", "tomar",
    "apnar", "amader", "tomader", "tader", "nijer", "shob", "shobai",
    "sobai", "kichu", "kichhu", "onek", "olpo", "beshi", "besi", "aro",
    "abar", "ekhane", "okhane", "sekhane", "shekhane", "kache", "kachhe",
    "dure", "upore", "niche", "bhitor", "bhitore", "baire", "shamne",
    "samne", "pichone", "pichhone", "dane", "bame", "majhe", "pashe",
    "jonno", "theke", "diye", "niye", "kore", "hole", "aage", "age",
    "sathe", "shathe", "charai", "chhara", "kintu", "tobe", "ebong",
    "othoba", "noy", "nei", "nai", "jodi", "tahole", "jokhon",
    "tarpor", "erpor", "prothom", "dwitiyo", "shesh", "sesh", "shuru",
    "majhkhane", "charpash", "charpashe", "bhitore", "bahire",
    # UI-তে আসতে পারে এমন বাক্যাংশের শব্দ
    "chaliye", "chalie", "firiye", "dekhte", "khelte", "jante", "bujhlam",
    "bujhte", "shikhte", "shikhun", "oviggota", "obhiggota", "nirapod",
    "shabdhan", "sabdhane", "shabdhane", "aram", "shanti", "shanti",
    "biroti", "bissram", "bishram", "chesta", "chesta", "safollo", "sofol",
    "bertho", "porajoy", "lakh", "hajar", "koti", "taka", "poisha",
    "poyesa", "dhonnobad", "dhonnobad", "shubhechha", "subhechha",
    "shagotom", "sagotom", "biday", "dekha", "shona", "bola", "jana",
}

# সন্দেহজনক, কিন্তু English শব্দ / ব্যক্তিনাম / সংক্ষেপ হিসেবেও বৈধ হতে পারে।
# এগুলো WARN — মানুষ দেখে সিদ্ধান্ত নেবে।
WARN_WORDS = {
    "jan",      # "ফিরে যান" — আবার January-র সংক্ষেপ / নাম
    "din",      # "দিন" — আবার English din (শব্দ)
    "mon",      # "মন" — আবার Mon (Monday) / নাম
    "bon",      # "বোন" — আবার French/নাম
    "gan",      # "গান" — আবার নাম
    "mash",     # "মাস" — আবার English mash
    "tara",     # "তারা" — আবার নাম
    "asha",     # "আশা" — আবার নাম
    "rani",     # "রানি" — আবার নাম
    "prem",     # "প্রেম" — আবার নাম
    "ma",       # "মা" — আবার সংক্ষেপ
    "kom",      # "কম" — সংক্ষিপ্ত, ভুল ধরা সহজ
    "sob",      # "সব" — আবার English sob
    "ki",       # "কি" — খুব ছোট
    "ke",       # "কে" — খুব ছোট
    "rod",      # "রোদ" — আবার English rod
    "pore",     # "পরে" — আবার English pore
    "rat",      # "রাত" — আবার English rat
    "joy",      # "জয়" — আবার English joy
    "gram",     # "গ্রাম" — আবার English gram
    "mach",     # "মাছ" — আবার Mach (গতি)
         # উপরে ERROR-এও আছে; এখানে রাখা হয়নি কার্যকরভাবে
    "hasan", "sumon", "rakib",  # নাম — WARN-ও নয়, নিচে allowlist-এ বাদ
}
# নাম/allowlist শব্দ WARN থেকে সরিয়ে দাও (false positive কমাতে)।
WARN_WORDS -= {"hasan", "sumon", "rakib"}

# English technical/UI শব্দ ও নাম — কখনোই flag নয় (তালিকার সঙ্গে মিললেও বাদ)।
ALLOWLIST = {
    "vr", "fps", "ipd", "fov", "cinema", "settings", "setting", "video",
    "photo", "photos", "sbs", "gamepad", "headset", "distortion",
    "chromatic", "vignette", "brightness", "dwell", "sensitivity",
    "preset", "presets", "vrbox", "cardboard", "shinecon", "generic",
    "rakib", "rakibul", "friend", "group", "md", "batashvr", "android",
    "kotlin", "opengl", "glsl", "shader", "texture", "battery", "clock",
    "date", "time", "home", "back", "exit", "start", "play", "pause",
    "language", "quality", "about", "developer", "version", "loading",
    "error", "saved", "reset", "alignment", "panel", "panels", "gaze",
    "recenter", "seated", "screen", "media", "choose", "continue",
    "warning", "heat", "sensor", "tap", "click", "controls", "hint",
    "on", "off", "ok", "yes", "no",  # "no" ERROR তালিকায় নেই, তবু নিরাপদ
}
ERROR_WORDS -= ALLOWLIST
WARN_WORDS -= ALLOWLIST
WARN_WORDS -= ERROR_WORDS

TOKEN_RE = re.compile(r"[A-Za-z]+")


class Finding:
    def __init__(self, path, line, word, level, context):
        self.path = path
        self.line = line
        self.word = word
        self.level = level
        self.context = context

    def __str__(self):
        ctx = self.context.strip()
        if len(ctx) > 100:
            ctx = ctx[:97] + "..."
        return f"{self.path}:{self.line}: {self.level} '{self.word}'  | {ctx}"


# ভিতরের identifier-জাতীয় string (thread-এর নাম "batash-head-tracker",
# prefs key "headset_preset", package নাম ইত্যাদি) UI লেখা নয় — বাদ।
# শর্ত: ফাঁকা জায়গা নেই, সব ছোট হরফ, মাঝে - _ . / : বিভাজক আছে।
# একক শব্দের UI লেখা ("Shuru") এতে বাদ পড়ে না, ধরা পড়ে।
IDENTIFIER_LIKE_RE = re.compile(r"^[a-z0-9]+(?:[-_./:][a-z0-9]+)+$")


def check_segment(path, text, start_line, findings):
    """একটা text অংশের (string/comment/text node) প্রতিটি শব্দ যাচাই করো।"""
    if IDENTIFIER_LIKE_RE.match(text.strip()):
        return
    for m in TOKEN_RE.finditer(text):
        word = m.group(0).lower()
        if word in ALLOWLIST:
            continue
        if word in ERROR_WORDS:
            level = "ERROR"
        elif word in WARN_WORDS:
            level = "WARN"
        else:
            continue
        line = start_line + text.count("\n", 0, m.start())
        line_text = text.split("\n")[line - start_line] if "\n" in text else text
        findings.append(Finding(path, line, m.group(0), level, line_text))


# ---------------------------------------------------------------------------
# Kotlin: string literal + comment বের করা
# ---------------------------------------------------------------------------

def strip_kotlin_templates(s):
    """String template ${...} ও $name বাদ দাও (ওগুলো code, UI লেখা নয়)।"""
    s = re.sub(r"\$\{[^}]*\}", " ", s)
    s = re.sub(r"\$[A-Za-z_][A-Za-z0-9_]*", " ", s)
    return s


def scan_kotlin(path, text, findings):
    i, n, line = 0, len(text), 1
    while i < n:
        c = text[i]
        two = text[i:i + 2]
        three = text[i:i + 3]
        if three == '"""':
            end = text.find('"""', i + 3)
            end = n if end == -1 else end
            seg = strip_kotlin_templates(text[i + 3:end])
            check_segment(path, seg, line, findings)
            line += text.count("\n", i, min(end + 3, n))
            i = min(end + 3, n)
        elif two == "//":
            end = text.find("\n", i)
            end = n if end == -1 else end
            check_segment(path, text[i + 2:end], line, findings)
            i = end
        elif two == "/*":
            end = text.find("*/", i + 2)
            end = n if end == -1 else end
            check_segment(path, text[i + 2:end], line, findings)
            line += text.count("\n", i, min(end + 2, n))
            i = min(end + 2, n)
        elif c == '"':
            j = i + 1
            buf = []
            while j < n and text[j] != '"' and text[j] != "\n":
                if text[j] == "\\" and j + 1 < n:
                    buf.append(text[j + 1])
                    j += 2
                else:
                    buf.append(text[j])
                    j += 1
            check_segment(path, strip_kotlin_templates("".join(buf)), line, findings)
            i = j + 1
        elif c == "'":
            # char literal — বাদ (যেমন '\n', 'x')
            j = i + 1
            while j < n and text[j] != "'" and text[j] != "\n":
                j += 2 if text[j] == "\\" else 1
            i = j + 1
        else:
            if c == "\n":
                line += 1
            i += 1


# ---------------------------------------------------------------------------
# XML: text node + attribute value + comment
# ---------------------------------------------------------------------------

def scan_xml(path, text, findings):
    def line_of(offset):
        return text.count("\n", 0, offset) + 1

    # comment
    for m in re.finditer(r"<!--(.*?)-->", text, re.DOTALL):
        check_segment(path, m.group(1), line_of(m.start(1)), findings)
    body = re.sub(r"<!--.*?-->", lambda m: "\n" * m.group(0).count("\n"),
                  text, flags=re.DOTALL)
    # attribute value: name="value" / name='value' (নাম scan নয়, মান scan)
    for m in re.finditer(r"""=\s*"([^"]*)"|=\s*'([^']*)'""", body):
        val = m.group(1) if m.group(1) is not None else m.group(2)
        start = m.start(1) if m.group(1) is not None else m.start(2)
        # @string/... , @mipmap/... জাতীয় reference বাদ
        if val.startswith(("@", "?", "#")):
            continue
        check_segment(path, val, line_of(start), findings)
    # text node: >...<
    for m in re.finditer(r">([^<]+)<", body):
        if m.group(1).strip():
            check_segment(path, m.group(1), line_of(m.start(1)), findings)


# ---------------------------------------------------------------------------
# মূল scan
# ---------------------------------------------------------------------------

def collect_files(root: Path):
    if root.is_file():
        return [root] if root.suffix in (".kt", ".xml") else []
    return sorted(
        p for p in root.rglob("*")
        if p.is_file() and p.suffix in (".kt", ".xml")
    )


def scan(root: Path):
    findings = []
    files = collect_files(root)
    for f in files:
        try:
            text = f.read_text(encoding="utf-8", errors="replace")
        except OSError as e:
            print(f"WARN: পড়া যায়নি {f}: {e}", file=sys.stderr)
            continue
        if f.suffix == ".kt":
            scan_kotlin(str(f), text, findings)
        else:
            scan_xml(str(f), text, findings)
    findings.sort(key=lambda x: (x.path, x.line, x.word.lower()))
    return files, findings


def self_test() -> int:
    cases = [
        # (নাম, ধরন, লেখা, প্রত্যাশিত ERROR শব্দ, প্রত্যাশিত WARN শব্দ)
        ("বাংলা UI পরিষ্কার", "kt",
         'val s = "শুরু করুন — বাতাস VR"\n', set(), set()),
        ("Banglish UI ধরা", "kt",
         'val s = "Shuru korun, ekhon khelun"\n',
         {"shuru", "korun", "ekhon", "khelun"}, set()),
        ("English technical পরিষ্কার", "kt",
         'val s = "Settings Cinema VR FPS IPD FOV SBS video photo"\n',
         set(), set()),
        ("app নাম Roman-এ ধরা", "kt",
         'val s = "Batas VR"\n', {"batas"}, set()),
        ("package/identifier false positive নয়", "kt",
         'package com.rakibfriendgroup.batashvr\nval batasCount = 1\n'
         'val s = "com.rakibfriendgroup.batashvr"\n', set(), set()),
        ("template বাদ", "kt",
         'val s = "FPS: ${fps} $name"\n', set(), set()),
        ("comment-এ Banglish ধরা", "kt",
         '// ekhon bondho hobe\nval x = 1\n', {"ekhon", "bondho", "hobe"}, set()),
        ("WARN শব্দ", "kt",
         'val s = "Jan 2026"\n', set(), {"jan"}),
        ("XML text+attribute", "xml",
         '<TextView android:text="Ghori dekhun" android:hint="Cinema"/>\n',
         {"ghori", "dekhun"}, set()),
        ("XML reference/tag নাম বাদ", "xml",
         '<TextView android:text="@string/app_name"/>\n', set(), set()),
        ("XML বাংলা পরিষ্কার", "xml",
         '<string name="app_name">বাতাস VR</string>\n', set(), set()),
        ("thread-এর নাম identifier, UI নয়", "kt",
         'val t = HandlerThread("batash-head-tracker")\n', set(), set()),
        ("একক শব্দের Banglish UI ধরা", "kt",
         'val s = "Shuru"\n', {"shuru"}, set()),
    ]
    failed = 0
    for name, kind, text, want_err, want_warn in cases:
        findings = []
        if kind == "kt":
            scan_kotlin("<self-test>", text, findings)
        else:
            scan_xml("<self-test>", text, findings)
        got_err = {f.word.lower() for f in findings if f.level == "ERROR"}
        got_warn = {f.word.lower() for f in findings if f.level == "WARN"}
        ok = got_err == want_err and got_warn == want_warn
        print(f"{'PASS' if ok else 'FAIL'}: {name}"
              + ("" if ok else f"  (ERROR পেলাম {sorted(got_err)}, চেয়েছিলাম "
                                f"{sorted(want_err)}; WARN পেলাম {sorted(got_warn)}, "
                                f"চেয়েছিলাম {sorted(want_warn)})"))
        failed += 0 if ok else 1
    print(f"self-test: {len(cases) - failed}/{len(cases)} pass")
    return 0 if failed == 0 else 1


def main(argv=None) -> int:
    ap = argparse.ArgumentParser(
        description="app/src/main-এর .kt/.xml-এ Banglish (Roman হরফে বাংলা) ধরো।")
    ap.add_argument("path", nargs="?", default=None,
                    help="scan করার folder/file (default: <repo>/app/src/main)")
    ap.add_argument("--strict", action="store_true",
                    help="WARN পেলেও exit code 1")
    ap.add_argument("--self-test", action="store_true",
                    help="নিজের পরীক্ষা চালিয়ে বেরিয়ে যাও")
    args = ap.parse_args(argv)

    if args.self_test:
        return self_test()

    if args.path:
        root = Path(args.path)
    else:
        root = Path(__file__).resolve().parent.parent / "app" / "src" / "main"

    if not root.exists():
        print(f"ERROR: scan করার জায়গা নেই: {root}", file=sys.stderr)
        return 2

    files, findings = scan(root)
    errors = [f for f in findings if f.level == "ERROR"]
    warns = [f for f in findings if f.level == "WARN"]

    for f in findings:
        print(f)
    print(f"---\nscan করা file: {len(files)}টি (.kt/.xml)  |  "
          f"ERROR (নিশ্চিত Banglish): {len(errors)}  |  WARN (সন্দেহজনক): {len(warns)}")
    if not files:
        print("WARN: কোনো .kt/.xml file পাওয়া যায়নি — অন্য টিমের code এখনো "
              "আসেনি হতে পারে; code এলে আবার চালাও।")
    if errors:
        print("FAIL: Banglish পাওয়া গেছে — বাংলা হরফে বদলাও (বা English toggle-এর "
              "English লেখা হলে শব্দটা যাচাই করো)।")
        return 1
    if warns and args.strict:
        print("FAIL (--strict): সন্দেহজনক শব্দ আছে — মানুষ দেখে নিশ্চিত করো।")
        return 1
    print("OK: নিশ্চিত Banglish পাওয়া যায়নি।")
    return 0


if __name__ == "__main__":
    sys.exit(main())
