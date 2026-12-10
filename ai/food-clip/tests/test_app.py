import asyncio
import io
import threading
import time

import httpx
import numpy as np
from fastapi.testclient import TestClient
from PIL import Image

import app as appmod
from fooddecide import decide, softmax_scores


def _png():
    b = io.BytesIO(); Image.new("RGB", (32, 24), (200, 100, 50)).save(b, "PNG"); return b.getvalue()


class SizeEncoder:
    """받은 사진 크기를 기록한다."""
    def __init__(self):
        self.size = None

    def __call__(self, img):
        self.size = img.size
        return appmod.TEXT[0].copy()


class FakeEncoder:
    """첫 번째 메뉴(쌀밥) 문장 임베딩을 그대로 돌려준다."""
    def __call__(self, img):
        return appmod.TEXT[0].copy()


def client():
    appmod.app.state.encoder = FakeEncoder()
    return TestClient(appmod.app)


def test_labels_and_embeddings_line_up():
    assert len(appmod.CODES) == appmod.TEXT.shape[0] == 521
    assert len(set(appmod.LABELS)) == len(appmod.LABELS)  # 같은 메뉴가 두 줄이면 확률이 반으로 나뉜다
    assert appmod.NEG.shape[1] == appmod.TEXT.shape[1]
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
    assert 1 <= len(j["candidates"]) <= 3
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


def test_only_jpeg_and_png_are_decoded():
    def saved(fmt):
        b = io.BytesIO(); Image.new("RGB", (32, 24), (200, 100, 50)).save(b, fmt); return b.getvalue()
    with client() as c:
        for fmt in ("JPEG", "PNG"):
            r = c.post("/v1/infer", data={"user_id": "1"}, files={"image": ("a", saved(fmt), "image/jpeg")})
            assert r.status_code == 200, fmt
        for fmt in ("BMP", "TIFF", "GIF", "WEBP", "PPM"):
            r = c.post("/v1/infer", data={"user_id": "1"}, files={"image": ("a.jpg", saved(fmt), "image/jpeg")})
            assert r.status_code == 400, fmt


def test_healthz():
    with client() as c:
        assert c.get("/healthz").json()["labels"] == 521


def test_low_confidence_is_not_decided():
    probs = np.array([0.4, 0.35, 0.25])
    decided, cands = decide(probs, ["a", "b", "c"], ["A", "B", "C"], threshold=0.5)
    assert decided is None and [x["code"] for x in cands] == ["a", "b", "c"]
    decided, _ = decide(np.array([0.6, 0.3, 0.1]), ["a", "b", "c"], ["A", "B", "C"], threshold=0.5)
    assert decided["code"] == "a"


def test_softmax_scores_sum_to_one():
    t = np.eye(3, dtype=np.float32)
    p, nf = softmax_scores(np.array([1.0, 0.0, 0.0]), t, 100.0)
    assert abs(p.sum() - 1) < 1e-6 and p.argmax() == 0 and nf == 0


def test_not_food_wins_means_no_decided():
    t = np.eye(3, dtype=np.float32)
    p, nf = softmax_scores(np.array([0.0, 0.0, 1.0]), t[:2], 100.0, t[2:])
    assert nf > 0.99
    decided, cands = decide(p, ["a", "b"], ["A", "B"], threshold=0.0, not_food=nf)
    assert decided is None and cands == []  # 음식 사진이 아니면 후보도 보여 주지 않는다


def test_tiny_candidates_are_dropped():
    decided, cands = decide(np.array([0.3, 0.01, 0.69]), ["a", "b", "c"], ["A", "B", "C"], threshold=0.5)
    assert [c["code"] for c in cands] == ["c", "a"] and decided["code"] == "c"


def test_exif_rotation_is_applied():
    enc = SizeEncoder(); appmod.app.state.encoder = enc
    im = Image.new("RGB", (40, 30)); ex = im.getexif(); ex[0x0112] = 6
    b = io.BytesIO(); im.save(b, "JPEG", exif=ex)
    with TestClient(appmod.app) as c:
        r = c.post("/v1/infer", data={"user_id": "1"}, files={"image": ("a.jpg", b.getvalue(), "image/jpeg")})
    assert r.status_code == 200 and enc.size == (30, 40)
    assert r.json()["candidates"][0]["bbox"] == [0, 0, 30, 40]


def test_big_photo_is_shrunk_and_bomb_is_400():
    enc = SizeEncoder(); appmod.app.state.encoder = enc
    b = io.BytesIO(); Image.new("RGB", (3000, 2000)).save(b, "PNG")
    with TestClient(appmod.app) as c:
        r = c.post("/v1/infer", data={"user_id": "1"}, files={"image": ("a.png", b.getvalue(), "image/png")})
        assert r.status_code == 200 and max(enc.size) <= 1024
        old = Image.MAX_IMAGE_PIXELS
        Image.MAX_IMAGE_PIXELS = 1000
        try:
            r = c.post("/v1/infer", data={"user_id": "1"}, files={"image": ("a.png", b.getvalue(), "image/png")})
        finally:
            Image.MAX_IMAGE_PIXELS = old
        assert r.status_code == 400


class SlowEncoder:
    """추론이 오래 걸리는 가짜. 스레드에서 돌아야 이벤트 루프가 멈추지 않는다."""
    def __init__(self, seconds):
        self.seconds = seconds
        self.running = 0
        self.most = 0
        self.lock = threading.Lock()

    def __call__(self, img):
        with self.lock:
            self.running += 1
            self.most = max(self.most, self.running)
        time.sleep(self.seconds)
        with self.lock:
            self.running -= 1
        return appmod.TEXT[0].copy()


def _infer_and_health_together(monkeypatch, seconds, wait_s):
    enc = SlowEncoder(seconds)
    appmod.app.state.encoder = enc
    monkeypatch.setattr(appmod, "QUEUE_WAIT_S", wait_s)
    # 시험마다 새 이벤트 루프를 쓰니 자리도 새로 만든다
    monkeypatch.setattr(appmod, "_SLOTS", asyncio.Semaphore(1))

    async def go():
        transport = httpx.ASGITransport(app=appmod.app)
        async with httpx.AsyncClient(transport=transport, base_url="http://t") as c:
            def infer():
                return c.post("/v1/infer", data={"user_id": "1"}, files={"image": ("a.png", _png(), "image/png")})

            first = asyncio.create_task(infer())
            await asyncio.sleep(0.05)
            second = asyncio.create_task(infer())
            t = time.time()
            health = await c.get("/healthz")
            health_s = time.time() - t
            return await first, await second, health, health_s

    return enc, asyncio.run(go())


def test_queue_wait_over_limit_is_503_and_health_is_not_blocked(monkeypatch):
    enc, (first, second, health, health_s) = _infer_and_health_together(monkeypatch, seconds=1.0, wait_s=0.2)
    assert first.status_code == 200
    assert second.status_code == 503 and second.json()["detail"]
    assert second.headers["retry-after"] == "5"
    assert health.status_code == 200 and health_s < 0.5  # 추론 중에도 상태 검사는 바로 답한다
    assert enc.most == 1


def test_waiting_within_limit_runs_one_at_a_time(monkeypatch):
    enc, (first, second, _, _) = _infer_and_health_together(monkeypatch, seconds=0.3, wait_s=5)
    assert first.status_code == 200 and second.status_code == 200
    assert enc.most == 1  # 한 번에 하나만 추론한다
    assert appmod._SLOTS._value == 1  # 끝나면 자리를 돌려준다


def test_bad_image_releases_slot(monkeypatch):
    monkeypatch.setattr(appmod, "_SLOTS", asyncio.Semaphore(1))
    with client() as c:
        r = c.post("/v1/infer", data={"user_id": "1"}, files={"image": ("a.jpg", b"hello", "image/jpeg")})
        assert r.status_code == 400
        r = c.post("/v1/infer", data={"user_id": "1"}, files={"image": ("a.jpg", _png(), "image/jpeg")})
        assert r.status_code == 200
    assert appmod._SLOTS._value == 1


def test_default_threshold_is_0_7():
    # 0.5~0.7 사이는 저장하지 않고 후보만 보여 준다(실사진에서 이 구간 저장의 틀린 비율이 높았다)
    decided, cands = decide(np.array([0.65, 0.3, 0.05]), ["a", "b", "c"], ["A", "B", "C"])
    assert decided is None and [c["code"] for c in cands] == ["a", "b", "c"]
    decided, _ = decide(np.array([0.72, 0.2, 0.08]), ["a", "b", "c"], ["A", "B", "C"])
    assert decided["code"] == "a"
