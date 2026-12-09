import sys
from pathlib import Path
from unittest.mock import MagicMock

import pytest

sys.path.insert(0, str(Path(__file__).resolve().parents[1]))
import push_listing as pl  # noqa: E402


class FakeMedia:
    def __init__(self, path, mimetype=None):
        self.path, self.mimetype = path, mimetype


def make_service():
    svc = MagicMock()
    svc.edits().insert().execute.return_value = {"id": "E1"}
    return svc


def names(svc):
    """Flattened ordered list of API method names called via .edits()...."""
    return [c[0] for c in svc.mock_calls]


def make_args(argv=()):
    return pl.parse_args(list(argv))


def test_collect_images_order(tmp_path):
    (tmp_path / "phoneScreenshots").mkdir()
    (tmp_path / "phoneScreenshots" / "02_b.png").write_bytes(b"x")
    (tmp_path / "phoneScreenshots" / "01_a.png").write_bytes(b"x")
    (tmp_path / "icon.png").write_bytes(b"x")
    res = pl.collect_images(tmp_path)
    assert [p.name for p in res["phoneScreenshots"]] == ["01_a.png", "02_b.png"]
    assert [p.name for p in res["icon"]] == ["icon.png"]
    assert "tvBanner" not in res


def test_dry_run_deletes_and_never_commits():
    svc = make_service()
    pl.run(svc, "pkg", make_args(), FakeMedia)
    all_calls = " ".join(names(svc))
    assert "validate" in all_calls
    assert "commit" not in all_calls
    assert svc.edits().delete.called
    assert svc.edits().listings().update.call_count == 2  # en-US + pl-PL


def test_commit_commits_and_does_not_delete():
    svc = make_service()
    pl.run(svc, "pkg", make_args(["--commit"]), FakeMedia)
    assert svc.edits().commit.called
    assert not svc.edits().delete.called


def test_edit_deleted_when_error_midway():
    svc = make_service()
    svc.edits().listings().update().execute.side_effect = RuntimeError("boom")
    with pytest.raises(RuntimeError):
        pl.run(svc, "pkg", make_args(["--commit"]), FakeMedia)
    assert svc.edits().delete.called
    assert not svc.edits().commit.called


def test_lang_filter():
    svc = make_service()
    svc.edits().listings().update.reset_mock()
    pl.run(svc, "pkg", make_args(["--lang", "pl-PL"]), FakeMedia)
    langs = [c.kwargs["language"] for c in svc.edits().listings().update.call_args_list]
    assert langs == ["pl-PL"]


def test_listing_body_content():
    svc = make_service()
    svc.edits().listings().update.reset_mock()
    pl.run(svc, "pkg", make_args(["--lang", "en-US", "--skip-images"]), FakeMedia)
    body = svc.edits().listings().update.call_args.kwargs["body"]
    assert body["title"] == "Tiwi"
    assert "TMDB" in body["fullDescription"]
    assert len(body["shortDescription"]) <= 80


def test_images_deleteall_before_upload_and_default_lang_only():
    svc = make_service()
    pl.run(svc, "pkg", make_args(["--lang", "en-US"]), FakeMedia)
    imgs = svc.edits().images()
    types = {c.kwargs["imageType"] for c in imgs.upload.call_args_list}
    assert {"icon", "featureGraphic", "tvBanner", "phoneScreenshots", "tvScreenshots"} <= types
    assert {c.kwargs["language"] for c in imgs.upload.call_args_list} == {"en-US"}
    assert imgs.deleteall.call_count == len(types)
    # for each type, deleteall happens before its first upload
    seq = [c for c in svc.mock_calls if c[0].endswith("deleteall") or c[0].endswith("upload")]
    seen_delete = set()
    for c in seq:
        t = c.kwargs["imageType"]
        if c[0].endswith("deleteall"):
            seen_delete.add(t)
        else:
            assert t in seen_delete


def test_details_include_contact_when_given():
    svc = make_service()
    pl.run(svc, "pkg", make_args(["--skip-images", "--contact-email", "a@b.c"]), FakeMedia)
    body = svc.edits().details().patch.call_args.kwargs["body"]
    assert body == {"defaultLanguage": "en-US", "contactEmail": "a@b.c"}


def test_commit_and_dry_run_conflict():
    with pytest.raises(SystemExit):
        pl.parse_args(["--commit", "--dry-run"])
