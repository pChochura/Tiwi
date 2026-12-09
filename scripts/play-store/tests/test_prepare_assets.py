import sys
from pathlib import Path

import pytest
from PIL import Image

sys.path.insert(0, str(Path(__file__).resolve().parents[1]))
import prepare_assets as pa  # noqa: E402


def test_crop_portrait_to_two_to_one():
    img = Image.new("RGB", (1082, 2426))
    out = pa.crop_to_max_ratio(img)
    assert out.size == (1082, 2164)


def test_crop_landscape_to_two_to_one():
    img = Image.new("RGB", (2426, 1081))
    out = pa.crop_to_max_ratio(img)
    assert out.size == (2162, 1081)


def test_cover_exact_size():
    assert pa.cover(Image.new("RGB", (1376, 768)), (1024, 500)).size == (1024, 500)


def test_to_rgb_drops_alpha():
    assert "A" not in pa.to_rgb(Image.new("RGBA", (10, 10), (1, 2, 3, 0))).getbands()


def test_icon_size():
    assert pa.render_icon().size == (512, 512)


@pytest.fixture(scope="module")
def built(tmp_path_factory):
    out = tmp_path_factory.mktemp("images")
    pa.build(out=out)
    return out


def test_built_assets_are_compliant(built):
    assert pa.check_all(built) == []


def test_checker_flags_bad_ratio(tmp_path):
    p = tmp_path / "bad.png"
    Image.new("RGB", (1000, 2500)).save(p)
    assert any("aspect" in e for e in pa.check_image(p, "screenshot"))


def test_checker_flags_alpha_and_size(tmp_path):
    p = tmp_path / "fg.png"
    Image.new("RGBA", (1024, 499)).save(p)
    errs = pa.check_image(p, "featureGraphic")
    assert any("1024x500" in e for e in errs) and any("alpha" in e for e in errs)
