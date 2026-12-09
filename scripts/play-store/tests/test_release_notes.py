import sys
from pathlib import Path

import pytest

sys.path.insert(0, str(Path(__file__).resolve().parents[1]))
import publish_to_play_store as pub  # noqa: E402


def make_listing(tmp_path, notes):
    for lang, text in notes.items():
        d = tmp_path / lang
        d.mkdir()
        (d / "release_notes.txt").write_text(text + "\n", encoding="utf-8")
    (tmp_path / "images").mkdir()
    return tmp_path


def test_multi_language_from_listing(tmp_path):
    base = make_listing(tmp_path, {"en-US": "Hello", "pl-PL": "Cześć"})
    res = pub.resolve_release_notes(None, None, "en-US", base)
    assert res == [{"language": "en-US", "text": "Hello"}, {"language": "pl-PL", "text": "Cześć"}]


def test_notes_override_listing(tmp_path):
    base = make_listing(tmp_path, {"en-US": "Hello", "pl-PL": "Cześć"})
    res = pub.resolve_release_notes("Custom", None, "pl-PL", base)
    assert res == [{"language": "pl-PL", "text": "Custom"}]


def test_notes_file_override(tmp_path):
    base = make_listing(tmp_path, {"en-US": "Hello"})
    f = tmp_path / "n.txt"
    f.write_text("From file\n")
    assert pub.resolve_release_notes(None, str(f), "en-US", base) == [{"language": "en-US", "text": "From file"}]


def test_too_long_rejected(tmp_path):
    base = make_listing(tmp_path, {"en-US": "x" * 501})
    with pytest.raises(SystemExit):
        pub.resolve_release_notes(None, None, "en-US", base)
    with pytest.raises(SystemExit):
        pub.resolve_release_notes("y" * 501, None, "en-US", base)


def test_no_listing_dir_gives_empty(tmp_path):
    assert pub.resolve_release_notes(None, None, "en-US", tmp_path / "missing") == []


def test_real_listing_has_both_languages():
    langs = {n["language"] for n in pub.resolve_release_notes(None, None, "en-US")}
    assert {"en-US", "pl-PL"} <= langs
