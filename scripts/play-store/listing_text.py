#!/usr/bin/env python3
"""Loads and validates the Play listing text in scripts/play-store/listing/<lang>/.

Usage: python listing_text.py   (exit code 1 on any violation)
"""
import re
import sys
from pathlib import Path

HERE = Path(__file__).resolve().parent
LISTING_DIR = HERE / "listing"

LIMITS = {"title": 30, "short": 80, "full": 4000, "release_notes": 500}
FILES = {
    "title": "title.txt",
    "short": "short.txt",
    "full": "full.txt",
    "release_notes": "release_notes.txt",
}
TMDB_NOTICE = "This product uses the TMDB API but is not endorsed or certified by TMDB."

# Terms that must never appear in store text (policy / legal positioning).
BANNED_PATTERNS = [
    r"free\s+(movies?|films?|tv|series|streaming)",
    r"watch\s+(for\s+)?free",
    r"stream\s+(any|every)thing",
    r"download\s+(movies?|films?)",
    r"\bfilman",
    r"\bpirat",
    r"\btorrent",
    r"\bcda\b|\bvidoza\b|\bdoodstream\b|\bstreamtape\b|\bmixdrop\b",
    r"za\s*darmo",
    r"darmowe\s+(filmy|seriale)",
    r"\bnetflix\b|\bdisney\+|\bhbo\b|\bprime\s+video\b",
    r"\bimdb\b",
]


def available_languages(base: Path = LISTING_DIR) -> list[str]:
    if not base.is_dir():
        return []
    return sorted(p.name for p in base.iterdir() if p.is_dir() and p.name != "images")


def load_language(lang: str, base: Path = LISTING_DIR) -> dict[str, str]:
    d = base / lang
    out: dict[str, str] = {}
    for key, fname in FILES.items():
        f = d / fname
        out[key] = f.read_text(encoding="utf-8").strip() if f.is_file() else ""
    return out


def validate_language(lang: str, texts: dict[str, str]) -> list[str]:
    errs: list[str] = []
    for key, limit in LIMITS.items():
        val = texts.get(key, "")
        if not val:
            errs.append(f"[{lang}] {key} is empty")
        elif len(val) > limit:
            errs.append(f"[{lang}] {key} is {len(val)} chars (limit {limit})")
    if TMDB_NOTICE not in texts.get("full", ""):
        errs.append(f"[{lang}] full description must contain the TMDB notice")
    for key, val in texts.items():
        for pat in BANNED_PATTERNS:
            m = re.search(pat, val, re.IGNORECASE)
            if m:
                errs.append(f"[{lang}] {key} contains banned term '{m.group(0)}'")
    return errs


def validate_all(base: Path = LISTING_DIR) -> list[str]:
    langs = available_languages(base)
    if not langs:
        return ["no language folders found"]
    errs: list[str] = []
    for lang in langs:
        errs += validate_language(lang, load_language(lang, base))
    return errs


def main() -> int:
    errs = validate_all()
    for lang in available_languages():
        t = load_language(lang)
        print(f"{lang}: " + ", ".join(f"{k}={len(v)}/{LIMITS[k]}" for k, v in t.items()))
    if errs:
        print("\n".join(f"ERROR: {e}" for e in errs), file=sys.stderr)
        return 1
    print("Listing text valid.")
    return 0


if __name__ == "__main__":
    sys.exit(main())
