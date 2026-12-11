"""data/labels.tsv 와 templates.json 의 문장으로 메뉴 문장 임베딩(data/text_emb.npy)을, negatives.txt 로 음식 아닌 문장 임베딩(neg_emb.npy)을 만든다.
메뉴를 더하거나 이름·묘사·문장을 바꿀 때 돌린다. 전체 모델(글자 쪽 포함)이 필요하다.
메뉴 하나의 임베딩: 묶음(EN·KO·DESC)마다 문장별 임베딩을 정규화해 평균 → 정규화, 묶음 벡터를 weights 대로 더해 다시 정규화.
  pip install torch transformers sentencepiece protobuf
  python tools/build_text_emb.py            # Hugging Face 에서 고정 리비전을 받는다
  FOOD_CLIP_SRC=/path/to/model python tools/build_text_emb.py"""
import json, os
from pathlib import Path

import numpy as np

D = Path(__file__).resolve().parent.parent / "data"


def text_features(model, proc, texts, torch):
    """문장들의 정규화된 임베딩 (문장 수, D).
    - 64토큰 max_length 패딩 뒤 input_ids 만 넘긴다. SigLIP 은 패딩까지 본 마지막 토큰으로 학습됐다.
      transformers 5 의 SiglipTokenizer 는 attention_mask 도 내는데, 이걸 넘기면 임베딩이 지금 text_emb.npy 와
      코사인 0.37 까지 달라진다(모델이 원래 보던 입력이 아님).
    - transformers 5 의 get_text_features 는 텐서가 아니라 pooler_output 을 가진 출력 객체를 돌려준다."""
    x = proc(text=list(texts), return_tensors="pt", padding="max_length", max_length=64, truncation=True)
    with torch.no_grad():
        f = model.get_text_features(input_ids=x["input_ids"])
    f = getattr(f, "pooler_output", f)
    return torch.nn.functional.normalize(f, dim=-1).numpy()


def main():
    import torch
    from transformers import AutoProcessor, SiglipModel

    meta = json.loads((D / "meta.json").read_text(encoding="utf-8"))
    tmpl = json.loads((D / "templates.json").read_text(encoding="utf-8"))
    src = os.environ.get("FOOD_CLIP_SRC") or meta["model"]
    kw = {} if os.environ.get("FOOD_CLIP_SRC") else {"revision": meta["revision"]}
    model = SiglipModel.from_pretrained(src, **kw).eval()
    proc = AutoProcessor.from_pretrained(os.environ.get("FOOD_CLIP_PROC", src), **kw)

    def embed(texts):
        return np.concatenate([text_features(model, proc, texts[i:i + 64], torch) for i in range(0, len(texts), 64)])

    lines = (D / "labels.tsv").read_text(encoding="utf-8").splitlines()
    head = lines[0].split("\t")
    rows = [dict(zip(head, l.split("\t"))) for l in lines[1:] if l.strip()]
    acc = None
    for g, ts in tmpl["groups"].items():
        e = np.stack([embed([t.format(**r) for r in rows]) for t in ts], 1).mean(1)
        e = tmpl["weights"][g] * e / np.linalg.norm(e, axis=1, keepdims=True)
        acc = e if acc is None else acc + e
    acc /= np.linalg.norm(acc, axis=1, keepdims=True)
    np.save(D / "text_emb.npy", acc.astype(np.float32))
    neg = [l.strip() for l in (D / "negatives.txt").read_text(encoding="utf-8").splitlines() if l.strip()]
    np.save(D / "neg_emb.npy", embed(neg).astype(np.float32))
    meta["logit_scale"] = round(float(model.logit_scale.detach().exp()), 3)
    (D / "meta.json").write_text(json.dumps(meta, ensure_ascii=False, indent=2) + "\n", encoding="utf-8")
    print(len(rows), "labels,", len(neg), "negatives")


if __name__ == "__main__":
    main()
