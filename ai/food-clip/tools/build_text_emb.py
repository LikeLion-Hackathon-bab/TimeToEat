"""data/labels.tsv 와 templates.json 의 문장으로 메뉴 문장 임베딩(data/text_emb.npy)을, negatives.txt 로 음식 아닌 문장 임베딩(neg_emb.npy)을 만든다.
메뉴를 더하거나 이름·묘사·문장을 바꿀 때 돌린다. 전체 모델(글자 쪽 포함)이 필요하다.
메뉴 하나의 임베딩: 묶음(EN·KO·DESC)마다 문장별 임베딩을 정규화해 평균 → 정규화, 묶음 벡터를 weights 대로 더해 다시 정규화.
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
tmpl = json.loads((D / "templates.json").read_text(encoding="utf-8"))
src = os.environ.get("FOOD_CLIP_SRC") or meta["model"]
kw = {} if os.environ.get("FOOD_CLIP_SRC") else {"revision": meta["revision"]}
model = SiglipModel.from_pretrained(src, **kw).eval()
proc = AutoProcessor.from_pretrained(os.environ.get("FOOD_CLIP_PROC", src), **kw)


def embed(texts):
    out = []
    for i in range(0, len(texts), 64):
        x = proc(text=texts[i:i + 64], return_tensors="pt", padding="max_length", max_length=64, truncation=True)
        with torch.no_grad():
            out.append(torch.nn.functional.normalize(model.get_text_features(**x), dim=-1).numpy())
    return np.concatenate(out)


lines = (D / "labels.tsv").read_text(encoding="utf-8").splitlines()
head = lines[0].split("\t")
rows = [dict(zip(head, l.split("\t"))) for l in lines[1:] if l.strip()]
acc = np.zeros((len(rows), model.config.text_config.projection_size if hasattr(model.config.text_config, "projection_size") else model.config.text_config.hidden_size), np.float32)
for g, ts in tmpl["groups"].items():
    e = np.stack([embed([t.format(**r) for r in rows]) for t in ts], 1).mean(1)
    acc += tmpl["weights"][g] * e / np.linalg.norm(e, axis=1, keepdims=True)
acc /= np.linalg.norm(acc, axis=1, keepdims=True)
np.save(D / "text_emb.npy", acc.astype(np.float32))
neg = [l.strip() for l in (D / "negatives.txt").read_text(encoding="utf-8").splitlines() if l.strip()]
np.save(D / "neg_emb.npy", embed(neg).astype(np.float32))
meta["logit_scale"] = round(float(model.logit_scale.exp()), 3)
(D / "meta.json").write_text(json.dumps(meta, ensure_ascii=False, indent=2) + "\n", encoding="utf-8")
print(len(rows), "labels,", len(neg), "negatives")
