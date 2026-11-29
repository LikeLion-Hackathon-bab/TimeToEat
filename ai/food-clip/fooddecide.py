"""이미지 임베딩과 메뉴 문장 임베딩으로 메뉴 후보와 결정을 만든다. torch 없이 numpy 만 쓴다."""
import numpy as np

UNKNOWN = "00000000"


def softmax_scores(image_emb, text_emb, scale, neg_emb=None):
    """메뉴 문장과 음식 아닌 문장을 함께 놓고 softmax 한다.
    돌려주는 값: (메뉴별 확률, 음식 아닌 쪽 확률 합). 둘을 더하면 1."""
    v = image_emb / np.linalg.norm(image_emb)
    allt = text_emb if neg_emb is None or len(neg_emb) == 0 else np.vstack([text_emb, neg_emb])
    s = (allt @ v) * scale
    s = np.exp(s - s.max())
    p = s / s.sum()
    n = len(text_emb)
    return p[:n], float(p[n:].sum())


def decide(probs, codes, labels, top_k=3, threshold=0.5, not_food=0.0):
    """메뉴 top_k 후보를 돌려준다. 1등 메뉴 확률이 threshold 이상이고 음식 아닌 쪽보다 클 때만 decided 를 채운다."""
    order = np.argsort(-probs)[:top_k]
    cands = [{"code": codes[i], "label": labels[i], "confidence": float(probs[i])} for i in order]
    ok = cands and cands[0]["confidence"] >= threshold and cands[0]["confidence"] > not_food
    return (cands[0] if ok else None), cands
