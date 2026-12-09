import sys
from pathlib import Path

sys.path.insert(0, str(Path(__file__).resolve().parents[1]))
import listing_text as lt  # noqa: E402


def good():
    return {
        "title": "Tiwi",
        "short": "Catalog and player",
        "full": "A client app.\n\n" + lt.TMDB_NOTICE,
        "release_notes": "Fixes.",
    }


def test_valid_passes():
    assert lt.validate_language("en-US", good()) == []


def test_too_long_title():
    t = good()
    t["title"] = "x" * 31
    assert any("title" in e and "limit 30" in e for e in lt.validate_language("en-US", t))


def test_missing_notice():
    t = good()
    t["full"] = "A client app."
    assert any("TMDB notice" in e for e in lt.validate_language("en-US", t))


def test_empty_field():
    t = good()
    t["short"] = ""
    assert any("short is empty" in e for e in lt.validate_language("en-US", t))


def test_banned_terms():
    for bad in ["Watch free movies", "Filman app", "pirated", "Oglądaj za darmo", "IMDb ratings"]:
        t = good()
        t["short"] = bad
        assert any("banned" in e for e in lt.validate_language("en-US", t)), bad


def test_real_listing_is_valid():
    assert lt.validate_all() == []


def test_real_listing_has_both_languages():
    assert {"en-US", "pl-PL"} <= set(lt.available_languages())
