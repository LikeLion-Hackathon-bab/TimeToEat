import asyncio
import hashlib
import io
import re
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
    # 예전 필드는 그대로 두고 model_version·items 만 더한다
    assert set(j) == {"request_id", "user_id", "decided", "candidates", "all_detections", "inference_time_ms",
                      "model_version", "items"}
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


def _png_with(chunk_type, payload):
    import struct, zlib
    def chunk(t, d):
        return struct.pack(">I", len(d)) + t + d + struct.pack(">I", zlib.crc32(t + d) & 0xFFFFFFFF)
    head = b"\x89PNG\r\n\x1a\n" + chunk(b"IHDR", struct.pack(">IIBBBBB", 2, 2, 8, 2, 0, 0, 0))
    body = chunk(b"IDAT", zlib.compress((b"\x00" + b"\x00" * 6) * 2))
    return head + chunk(chunk_type, payload) + body + chunk(b"IEND", b"")


def test_broken_metadata_is_400_not_500():
    """풀면 아주 커지는 글 조각·색 정보, 깨진 EXIF 가 든 PNG 는 서버 오류(500)가 아니라 400.
    500 이면 Spring 이 같은 사진을 여러 번 다시 보낸다."""
    import zlib
    bomb = zlib.compress(b"a" * 50_000_000, 9)
    cases = {
        "zTXt": _png_with(b"zTXt", b"k\x00\x00" + bomb),
        "iCCP": _png_with(b"iCCP", b"p\x00\x00" + bomb),
        "eXIf": _png_with(b"eXIf", b"MM\x00\x2a\xff\xff\xff\xff"),
    }
    with client() as c:
        for name, raw in cases.items():
            r = c.post("/v1/infer", data={"user_id": "1"}, files={"image": ("a.png", raw, "image/png")})
            assert r.status_code in (200, 400), (name, r.status_code)
            assert r.status_code == 400 or name == "eXIf", (name, r.status_code)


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


NOODLE = appmod.CODES.index("02011010")  # 라면(면 대분류, 쌀밥과 다름)


class BatchEncoder:
    """운영 SiglipEncoder 처럼 encode·batch 가 있는 가짜. 전체 사진 = 쌀밥, 창 = crop_emb, 밀집 = dense."""
    def __init__(self, whole=0, crop=NOODLE, dense=None):
        self.whole = appmod.TEXT[whole].copy() if isinstance(whole, int) else whole
        self.crop = appmod.TEXT[crop].copy() if isinstance(crop, int) else crop
        self.dense = dense
        self.calls = []

    def __call__(self, img):
        self.calls.append("call")
        return self.whole.copy()

    def encode(self, img, dense=False):
        self.calls.append("encode")
        return self.whole.copy(), (self.dense if dense else None)

    def batch(self, imgs):
        self.calls.append(("batch", [i.size for i in imgs]))
        return np.stack([self.crop] * len(imgs))


def _infer(enc, img=None):
    appmod.app.state.encoder = enc
    b = io.BytesIO(); (img or Image.new("RGB", (400, 300), (200, 100, 50))).save(b, "PNG")
    with TestClient(appmod.app) as c:
        r = c.post("/v1/infer", data={"user_id": "1"}, files={"image": ("a.png", b.getvalue(), "image/png")})
    assert r.status_code == 200
    return r.json()


def test_model_version_format():
    sha = hashlib.sha256((appmod.DATA / "text_emb.npy").read_bytes()).hexdigest()[:8]
    msha = hashlib.sha256((appmod.DATA / "multi_config.json").read_bytes()).hexdigest()[:8]
    assert appmod.MODEL_VERSION == f"siglip-base-patch16-256-multilingual@8952a4e+labels.{sha}+rules.2+multi.{msha}"
    assert appmod.model_version(False).endswith("+rules.2+multi.off")  # FOOD_CLIP_MULTI=0 이면 버전도 다르다
    assert re.fullmatch(r"[\w.-]+@[0-9a-f]{7}\+labels\.[0-9a-f]{8}\+rules\.\w+\+multi\.(off|[0-9a-f]{8})", appmod.MODEL_VERSION)
    assert len(appmod.MODEL_VERSION) <= 120  # Spring meal_suggestion.model_version VARCHAR(120)
    j = _infer(BatchEncoder())
    assert j["model_version"] == appmod.MODEL_VERSION
    with client() as c:
        assert c.get("/healthz").json()["model_version"] == appmod.MODEL_VERSION


def test_items_main_first_then_other_menus():
    enc = BatchEncoder()
    j = _infer(enc)
    assert j["decided"]["code"] == appmod.CODES[0]
    assert [i["code"] for i in j["items"]] == [appmod.CODES[0], appmod.CODES[NOODLE]]
    main, other = j["items"]
    assert main["main"] is True and main["bbox"] == [0, 0, 400, 300] and main["label"] == "쌀밥"
    assert other["main"] is False and other["confidence"] >= 0.8
    x, y, w, h = other["bbox"]  # 창 상자, 원본 픽셀 [x, y, w, h]
    assert 0 <= x and 0 <= y and x + w <= 400 and y + h <= 300 and (w, h) == (240, 180)
    assert set(main) == set(other) == {"code", "label", "confidence", "bbox", "main"}
    # 전체 1장은 encode, 창 4장은 한 배치
    assert enc.calls[0] == "encode" and enc.calls[1][0] == "batch" and len(enc.calls[1][1]) == 4 and len(enc.calls) == 2


def test_items_bbox_is_original_pixels():
    enc = BatchEncoder()
    j = _infer(enc, Image.new("RGB", (2000, 1000), (200, 100, 50)))  # 1024 안으로 줄여 인코딩
    assert j["items"][0]["bbox"] == [0, 0, 2000, 1000]
    w, h = j["items"][1]["bbox"][2:]
    assert abs(w - 1200) <= 2 and abs(h - 600) <= 2  # 줄인 사진에서 잘라 원본으로 늘리니 1~2픽셀 차이는 난다


def test_decided_and_candidates_do_not_change_with_items():
    on = _infer(BatchEncoder())
    off = _infer(FakeEncoder())  # batch 가 없으면 예전처럼 1장만
    assert off["items"] == []
    for k in ("decided", "candidates", "all_detections"):
        assert on[k] == off[k]


def test_multi_off_switch(monkeypatch):
    monkeypatch.setattr(appmod, "MULTI", False)
    enc = BatchEncoder()
    j = _infer(enc)
    assert j["items"] == [] and j["decided"]["code"] == appmod.CODES[0]
    assert enc.calls == ["call"]  # 1장만 인코딩


def test_not_food_has_no_items_and_skips_crops():
    enc = BatchEncoder(whole=appmod.NEG[0].copy())
    j = _infer(enc)
    assert j["decided"] is None and j["candidates"] == [] and j["items"] == []
    assert enc.calls == ["encode"]


def test_same_major_is_kept_once_and_low_scores_are_dropped():
    # 창이 쌀밥과 같은 밥 대분류(01)를 보면 넣지 않는다
    rice2 = next(i for i, c in enumerate(appmod.CODES) if c[:2] == "01" and i != 0)
    j = _infer(BatchEncoder(crop=rice2))
    assert [i["code"] for i in j["items"]] == [appmod.CODES[0]]
    # 창이 어중간하면(두 메뉴 평균) 문턱을 못 넘는다
    mix = appmod.TEXT[NOODLE] + appmod.TEXT[NOODLE + 1]
    j = _infer(BatchEncoder(crop=mix))
    assert [i["code"] for i in j["items"]] == [appmod.CODES[0]]


def test_dense_patches_add_menu():
    soup = next(i for i, c in enumerate(appmod.CODES) if c[:2] == "04")
    mix = appmod.TEXT[NOODLE] + appmod.TEXT[NOODLE + 1]
    dense = np.stack([appmod.TEXT[soup]] * 256)  # 16x16 패치
    j = _infer(BatchEncoder(crop=mix, dense=dense))
    assert [i["code"] for i in j["items"]] == [appmod.CODES[0], appmod.CODES[soup]]
    assert j["items"][1]["main"] is False


def test_items_at_most_4_and_main_flag_without_decided():
    mf = appmod.MF
    codes = [next(i for i, c in enumerate(appmod.CODES) if c[:2] == m) for m in ("02", "04", "06", "08", "10")]
    crops = np.stack([appmod.TEXT[i] for i in codes[:4]])
    boxes = mf.windows(100, 100)
    whole = appmod.TEXT[codes[4]]
    items = mf.items(whole, crops, boxes, None, (100, 100), (100, 100), None, appmod.CODES[codes[4]])
    assert len(items) == 4
    assert [i["main"] for i in items].count(True) <= 1
    assert all(i["main"] == (i["code"] == appmod.CODES[codes[4]]) for i in items)
