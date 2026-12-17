import json
import sys
from pathlib import Path

sys.path.insert(0, str(Path(__file__).resolve().parents[1] / "tools"))
import smoke_items as s  # noqa: E402

MV = "siglip-base-patch16-256-multilingual@8952a4e+labels.1a2b3c4d+rules.2+multi.5e6f7a8b"
W, H = 5000, 5000


def food(**kw):
    r = {"model_version": MV,
         "decided": {"code": "04013014", "label": "삼계탕", "confidence": 0.9},
         "candidates": [{"code": "04013014", "label": "삼계탕", "confidence": 0.9}],
         "items": [{"code": "04013014", "label": "삼계탕", "confidence": 0.9, "bbox": [0, 0, W, H], "main": True},
                   {"code": "12011001", "label": "갓김치", "confidence": 0.85, "bbox": [0, 2000, 3000, 3000], "main": False}]}
    r.update(kw)
    return r


def test_food_with_items_passes():
    assert s.check(food(), "food", W, H) == []


def test_food_without_items_fails():
    assert any("items 가 비었다" in e for e in s.check(food(items=[]), "food", W, H))


def test_food_seen_as_not_food_fails():
    assert any("candidates 가 비었다" in e for e in s.check(food(candidates=[], items=[]), "food", W, H))


def test_multi_off_fails():
    errs = s.check(food(model_version=MV.replace("multi.5e6f7a8b", "multi.off")), "food", W, H)
    assert any("model_version" in e for e in errs)


def test_old_response_without_items_fails():
    r = food()
    del r["items"]
    assert s.check(r, "food", W, H) == ["items 가 없다(여러 메뉴 응답이 아님)"]


def test_bbox_outside_image_fails():
    r = food()
    r["items"][1]["bbox"] = [4000, 4000, 2000, 2000]
    assert any("밖" in e for e in s.check(r, "food", W, H))


def test_main_must_be_decided_over_whole_image():
    r = food()
    r["items"][0]["bbox"] = [0, 0, 100, 100]
    assert any("items[0]" in e for e in s.check(r, "food", W, H))


def test_without_decided_any_valid_items_pass():
    r = food(decided=None)
    r["items"][0]["main"] = True
    assert s.check(r, "food", W, H) == []


def test_not_food_must_have_no_items():
    assert s.check({"model_version": MV, "candidates": [], "items": []}, "notfood", 320, 240) == []
    assert s.check(food(), "notfood", W, H)


def test_main_prints_and_returns_code(tmp_path, capsys):
    p = tmp_path / "r.json"
    p.write_text(json.dumps(food()), encoding="utf-8")
    assert s.main(["x", str(p), "food", str(W), str(H)]) == 0
    assert "items=2" in capsys.readouterr().out
    p.write_text(json.dumps(food(items=[])), encoding="utf-8")
    assert s.main(["x", str(p), "food", str(W), str(H)]) == 1


# 실제 앱 응답(가짜 인코더)으로 검사기를 맞춰 본다. CI 스모크와 같은 CC0 사진을 쓴다.
PHOTO = Path(__file__).resolve().parents[3] / "ops/cdn/menu-photo-v5/menu/p/04013014-v5-480.webp"


def _photo(size):
    from PIL import Image
    return Image.open(PHOTO).convert("RGB").resize(size)


def test_checker_passes_when_window_path_runs():
    from test_app import BatchEncoder, _infer
    j = _infer(BatchEncoder(), _photo((1200, 900)))
    assert s.check(j, "food", 1200, 900) == []


def test_checker_fails_when_window_path_is_skipped():
    from test_app import FakeEncoder, _infer
    j = _infer(FakeEncoder(), _photo((1200, 900)))  # batch 가 없으면 창을 인코딩하지 않는다(items 빈 목록)
    assert any("items 가 비었다" in e for e in s.check(j, "food", 1200, 900))
