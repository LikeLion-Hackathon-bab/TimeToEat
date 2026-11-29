"""메뉴 사진 인식 서버. gosua/food-ai:1.3.4 와 같은 주소·요청·응답 형식을 쓴다.
POST /v1/infer (multipart: user_id, image) → {request_id, user_id, decided, candidates, all_detections, inference_time_ms}
모델: SigLIP 다국어(Apache-2.0) 제로샷. 메뉴 문장 임베딩은 data/text_emb.npy 에 미리 만들어 둔다."""
import io, json, os, time, uuid
from contextlib import asynccontextmanager
from pathlib import Path

import numpy as np
from fastapi import FastAPI, File, Form, HTTPException, UploadFile
from PIL import Image, UnidentifiedImageError

from fooddecide import decide, softmax_scores

DATA = Path(os.environ.get("FOOD_CLIP_DATA", Path(__file__).parent / "data"))
MODEL_DIR = os.environ.get("FOOD_CLIP_MODEL", "/models/vision")
THRESHOLD = float(os.environ.get("FOOD_CLIP_THRESHOLD", "0.5"))
TOP_K = int(os.environ.get("FOOD_CLIP_TOP_K", "3"))
MAX_BYTES = int(os.environ.get("FOOD_CLIP_MAX_BYTES", str(15 * 1024 * 1024)))

META = json.loads((DATA / "meta.json").read_text(encoding="utf-8"))
_rows = [l.split("\t") for l in (DATA / "labels.tsv").read_text(encoding="utf-8").splitlines()[1:] if l.strip()]
CODES = [r[0] for r in _rows]
LABELS = [r[1] for r in _rows]
TEXT = np.load(DATA / "text_emb.npy")
assert TEXT.shape[0] == len(CODES), "text_emb.npy 와 labels.tsv 줄 수가 다름"


class SiglipEncoder:
    def __init__(self, path: str):
        import torch
        from transformers import SiglipImageProcessor, SiglipVisionModel
        torch.set_num_threads(int(os.environ.get("FOOD_CLIP_THREADS", "2")))
        self.torch = torch
        self.model = SiglipVisionModel.from_pretrained(path).eval()
        self.proc = SiglipImageProcessor.from_pretrained(path)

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


@app.post("/v1/infer")
async def infer(user_id: str = Form(...), image: UploadFile = File(...)):
    raw = await image.read()
    if not raw or len(raw) > MAX_BYTES:
        raise HTTPException(400, "image is empty or too large")
    try:
        img = Image.open(io.BytesIO(raw))
        img = img.convert("RGB")
    except (UnidentifiedImageError, OSError):
        raise HTTPException(400, "unsupported image")
    t = time.time()
    probs = softmax_scores(app.state.encoder(img), TEXT, META["logit_scale"])
    decided, cands = decide(probs, CODES, LABELS, TOP_K, THRESHOLD)
    box = [0, 0, img.width, img.height]
    for c in cands:
        c["bbox"] = box
    return {
        "request_id": str(uuid.uuid4()),
        "user_id": user_id,
        "decided": decided,
        "candidates": cands,
        "all_detections": cands,
        "inference_time_ms": int((time.time() - t) * 1000),
    }
