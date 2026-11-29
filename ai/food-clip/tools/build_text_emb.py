"""data/labels.tsv 와 meta.json 의 문장으로 메뉴 문장 임베딩(data/text_emb.npy)을, negatives.txt 로 음식 아닌 문장 임베딩(neg_emb.npy)을 만든다.
메뉴를 더하거나 영어 설명·문장을 바꿀 때 돌린다. 전체 모델(글자 쪽 포함)이 필요하다.
  pip install torch transformers sentencepiece protobuf
  python tools/build_text_emb.py            # Hugging Face 에서 고정 리비전을 받는다
  FOOD_CLIP_SRC=/path/to/model python tools/build_text_emb.py"""
import json, os
from pathlib import Path

import numpy as np
import torch
from transformers import AutoProcessor, SiglipModel

D = Path(__file__).resolve().parent.parent / "data"
meta = json.loads((D / "meta.json").read_text(encoding="utf-8"))
src = os.environ.get("FOOD_CLIP_SRC") or meta["model"]
kw = {} if os.environ.get("FOOD_CLIP_SRC") else {"revision": meta["revision"]}
model = SiglipModel.from_pretrained(src, **kw).eval()
proc = AutoProcessor.from_pretrained(os.environ.get("FOOD_CLIP_PROC", src), **kw)
rows = [l.split("\t") for l in (D / "labels.tsv").read_text(encoding="utf-8").splitlines()[1:] if l.strip()]
out = []
for code, label, en in rows:
    txt = [t.format(label=label, en=en) for t in meta["templates"]]
    x = proc(text=txt, return_tensors="pt", padding="max_length", max_length=64, truncation=True)
    with torch.no_grad():
        e = torch.nn.functional.normalize(model.get_text_features(**x), dim=-1).mean(0)
    out.append(torch.nn.functional.normalize(e, dim=0).numpy())
np.save(D / "text_emb.npy", np.stack(out).astype(np.float32))
neg = [l.strip() for l in (D / "negatives.txt").read_text(encoding="utf-8").splitlines() if l.strip()]
x = proc(text=neg, return_tensors="pt", padding="max_length", max_length=64, truncation=True)
with torch.no_grad():
    ne = torch.nn.functional.normalize(model.get_text_features(**x), dim=-1).numpy()
np.save(D / "neg_emb.npy", ne.astype(np.float32))
meta["logit_scale"] = round(float(model.logit_scale.exp()), 3)
(D / "meta.json").write_text(json.dumps(meta, ensure_ascii=False, indent=2) + "\n", encoding="utf-8")
print(len(out), "labels")
