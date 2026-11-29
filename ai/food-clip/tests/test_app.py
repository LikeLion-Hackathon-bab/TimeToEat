import io

import numpy as np
from fastapi.testclient import TestClient
from PIL import Image

import app as appmod
from fooddecide import decide, softmax_scores


def _png():
    b = io.BytesIO(); Image.new("RGB", (32, 24), (200, 100, 50)).save(b, "PNG"); return b.getvalue()


class FakeEncoder:
    """첫 번째 메뉴(쌀밥) 문장 임베딩을 그대로 돌려준다."""
    def __call__(self, img):
        return appmod.TEXT[0].copy()


def client():
    appmod.app.state.encoder = FakeEncoder()
    return TestClient(appmod.app)


def test_labels_and_embeddings_line_up():
    assert len(appmod.CODES) == appmod.TEXT.shape[0] == 399
    assert len(set(appmod.CODES)) == len(appmod.CODES)
    assert "00000000" not in appmod.CODES
    assert np.allclose(np.linalg.norm(appmod.TEXT, axis=1), 1, atol=1e-4)


def test_infer_matches_food_ai_contract():
    with client() as c:
        r = c.post("/v1/infer", data={"user_id": "7"}, files={"image": ("a.jpg", _png(), "image/jpeg")})
    assert r.status_code == 200
    j = r.json()
    assert set(j) == {"request_id", "user_id", "decided", "candidates", "all_detections", "inference_time_ms"}
    assert j["user_id"] == "7"
    assert j["decided"]["code"] == appmod.CODES[0] and j["decided"]["label"] == "쌀밥"
    assert len(j["candidates"]) == 3
    assert set(j["candidates"][0]) == {"code", "label", "confidence", "bbox"}
    assert j["candidates"][0]["bbox"] == [0, 0, 32, 24]


def test_user_id_is_required_like_food_ai():
    with client() as c:
        r = c.post("/v1/infer", files={"image": ("a.jpg", _png(), "image/jpeg")})
    assert r.status_code == 422


def test_not_an_image_is_400():
    with client() as c:
        r = c.post("/v1/infer", data={"user_id": "1"}, files={"image": ("a.jpg", b"hello", "image/jpeg")})
    assert r.status_code == 400


def test_healthz():
    with client() as c:
        assert c.get("/healthz").json()["labels"] == 399


def test_low_confidence_is_not_decided():
    probs = np.array([0.4, 0.35, 0.25])
    decided, cands = decide(probs, ["a", "b", "c"], ["A", "B", "C"], threshold=0.5)
    assert decided is None and [x["code"] for x in cands] == ["a", "b", "c"]
    decided, _ = decide(np.array([0.6, 0.3, 0.1]), ["a", "b", "c"], ["A", "B", "C"], threshold=0.5)
    assert decided["code"] == "a"


def test_softmax_scores_sum_to_one():
    t = np.eye(3, dtype=np.float32)
    p = softmax_scores(np.array([1.0, 0.0, 0.0]), t, 100.0)
    assert abs(p.sum() - 1) < 1e-6 and p.argmax() == 0
