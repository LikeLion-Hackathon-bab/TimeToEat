"""메뉴 사진 인식 서버. gosua/food-ai:1.3.4 와 같은 주소·요청·응답 형식을 쓴다.
POST /v1/infer (multipart: user_id, image) → {request_id, user_id, decided, candidates, all_detections, inference_time_ms}
모델: SigLIP 다국어(Apache-2.0) 제로샷. 메뉴 문장 임베딩은 data/text_emb.npy 에 미리 만들어 둔다."""
import asyncio, io, json, os, time, uuid, warnings
from contextlib import asynccontextmanager
from pathlib import Path

import numpy as np
from fastapi import FastAPI, File, Form, HTTPException, UploadFile
from fastapi.responses import JSONResponse
from PIL import Image, ImageOps, UnidentifiedImageError
from starlette.concurrency import run_in_threadpool

from fooddecide import decide, softmax_scores

DATA = Path(os.environ.get("FOOD_CLIP_DATA", Path(__file__).parent / "data"))
MODEL_DIR = os.environ.get("FOOD_CLIP_MODEL", "/models/vision")
# 1등 확률이 이 값 이상이면 식사 기록에 바로 저장한다. 실사진 dev 에서 0.5 는 저장의 17% 가 틀렸고 0.7 은 6% 였다.
THRESHOLD = float(os.environ.get("FOOD_CLIP_THRESHOLD", "0.7"))
TOP_K = int(os.environ.get("FOOD_CLIP_TOP_K", "3"))
MAX_BYTES = int(os.environ.get("FOOD_CLIP_MAX_BYTES", str(15 * 1024 * 1024)))
# Spring 은 25MP 까지만 보낸다. 그보다 큰 사진은 풀기 전에 막는다(88MP 를 풀면 1.9GB 를 쓴다).
Image.MAX_IMAGE_PIXELS = int(os.environ.get("FOOD_CLIP_MAX_PIXELS", "30000000"))
# Spring 은 JPEG·PNG 만 보낸다(다른 형식은 JPEG 로 바꿔 보냄). 그 밖의 형식은 디코더를 거치지 않고 400 으로 돌려보낸다.
FORMATS = ("JPEG", "PNG")
# 사진 풀기·추론은 CPU 를 오래 쓴다. 이벤트 루프에서 돌리면 그동안 /healthz 와 다른 요청이 멈춘다.
# 그래서 스레드에서 돌리되, 한 번에 CONCURRENCY 개만 돌린다(스레드 40개가 한꺼번에 추론하면 메모리가 모자란다).
# 자리를 QUEUE_WAIT_S 초 안에 못 얻으면 503 으로 돌려보낸다. Spring 이 5초·30초 뒤 다시 보낸다.
CONCURRENCY = int(os.getenv("FOOD_CLIP_CONCURRENCY", "1"))
QUEUE_WAIT_S = float(os.getenv("FOOD_CLIP_QUEUE_WAIT_S", "8"))
_SLOTS = asyncio.Semaphore(CONCURRENCY)

META = json.loads((DATA / "meta.json").read_text(encoding="utf-8"))
_rows = [l.split("\t") for l in (DATA / "labels.tsv").read_text(encoding="utf-8").splitlines()[1:] if l.strip()]
CODES = [r[0] for r in _rows]
LABELS = [r[1] for r in _rows]
TEXT = np.load(DATA / "text_emb.npy")
assert TEXT.shape[0] == len(CODES), "text_emb.npy 와 labels.tsv 줄 수가 다름"
# 음식이 아닌 사진(사람, 방, 영수증 등) 문장. 이쪽 확률이 1등 메뉴보다 크면 후보도 결정도 비운다.
NEG = np.load(DATA / "neg_emb.npy")


class SiglipEncoder:
    def __init__(self, path: str):
        import torch
        # transformers 5 의 SiglipImageProcessor 는 torchvision 을 쓴다(이미지에 없음). 4.x 때와 같은 PIL 전처리를 쓰려고 Pil 쪽을 쓴다.
        from transformers import SiglipImageProcessorPil, SiglipVisionModel
        torch.set_num_threads(int(os.environ.get("FOOD_CLIP_THREADS", "2")))
        self.torch = torch
        self.model = SiglipVisionModel.from_pretrained(path).eval()
        self.proc = SiglipImageProcessorPil.from_pretrained(path)

    def __call__(self, img: Image.Image) -> np.ndarray:
        x = self.proc(images=img, return_tensors="pt")["pixel_values"]
        with self.torch.inference_mode():
            return self.model(pixel_values=x).pooler_output[0].numpy()


@asynccontextmanager
async def lifespan(a: FastAPI):
    # 시험에서는 가짜 인코더를 먼저 넣어 둔다. 그때는 모델을 읽지 않는다.
    if getattr(a.state, "encoder", None) is None:
        a.state.encoder = SiglipEncoder(MODEL_DIR)
    yield


app = FastAPI(title="food-clip", lifespan=lifespan)
app.state.encoder = None


@app.get("/healthz")
def healthz():
    if app.state.encoder is None:
        raise HTTPException(503, "model not loaded")
    return {"status": "ok", "model": META["model"], "labels": len(CODES)}


def _prepare(raw: bytes):
    """사진을 풀어 RGB 로 바꾸고 1024 안으로 줄인다. 돌려주는 크기는 회전을 반영한 원본 크기."""
    try:
        with warnings.catch_warnings():
            # MAX_IMAGE_PIXELS 를 넘으면 경고가 아니라 오류로 받아 400 으로 돌려준다
            warnings.simplefilter("error", Image.DecompressionBombWarning)
            img = Image.open(io.BytesIO(raw), formats=FORMATS)
        w, h = img.size
        if img.getexif().get(0x0112) in (5, 6, 7, 8):
            w, h = h, w
        img.draft("RGB", (1024, 1024))  # JPEG 는 풀 때부터 줄여서 시간·메모리를 아낀다
        img = ImageOps.exif_transpose(img)  # 휴대폰 세로 사진의 회전 정보를 반영
        img = img.convert("RGB")
        img.thumbnail((1024, 1024))
    except (UnidentifiedImageError, OSError, Image.DecompressionBombError, Image.DecompressionBombWarning):
        raise HTTPException(400, "unsupported image")
    return img, w, h


def _run(raw: bytes):
    img, w, h = _prepare(raw)
    t = time.time()
    emb = app.state.encoder(img)
    return emb, w, h, int((time.time() - t) * 1000)


@app.post("/v1/infer")
async def infer(user_id: str = Form(...), image: UploadFile = File(...)):
    raw = await image.read()
    if not raw or len(raw) > MAX_BYTES:
        raise HTTPException(400, "image is empty or too large")
    try:
        await asyncio.wait_for(_SLOTS.acquire(), timeout=QUEUE_WAIT_S)
    except asyncio.TimeoutError:
        return JSONResponse({"detail": "busy, try again later"}, status_code=503, headers={"Retry-After": "5"})
    try:
        emb, w, h, took_ms = await run_in_threadpool(_run, raw)
    finally:
        _SLOTS.release()
    probs, not_food = softmax_scores(emb, TEXT, META["logit_scale"], NEG)
    decided, cands = decide(probs, CODES, LABELS, TOP_K, THRESHOLD, not_food)
    box = [0, 0, w, h]
    for c in cands:
        c["bbox"] = box
    return {
        "request_id": str(uuid.uuid4()),
        "user_id": user_id,
        "decided": decided,
        "candidates": cands,
        "all_detections": cands,
        "inference_time_ms": took_ms,
    }
