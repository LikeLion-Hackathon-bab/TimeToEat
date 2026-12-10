"""이미지 임베딩과 메뉴 문장 임베딩으로 메뉴 후보와 결정을 만든다. torch 없이 numpy 만 쓴다."""
import numpy as np

UNKNOWN = "00000000"
# 결정 규칙(문턱·후보 수·음식 아님 처리)을 바꾸면 올린다. 응답의 model_version 끝에 붙는다.
RULES_VERSION = "2"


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


MIN_CANDIDATE = 0.02  # 이보다 낮은 후보는 사용자에게 보여 줘도 도움이 안 된다


def decide(probs, codes, labels, top_k=3, threshold=0.7, not_food=0.0):
    """메뉴 top_k 후보와 decided 를 돌려준다.
    - 음식 아닌 문장 쪽 확률 합이 1등 메뉴보다 크면 음식 사진이 아니라고 보고 후보도 비운다.
      (빈 화면·영수증 사진에서 not_food 가 0.99 를 넘고 메뉴는 0.00 대였다)
    - decided 는 1등 메뉴 확률이 threshold 이상일 때만. threshold 가 0.5 이상이면 확률 합이 1이라 음식 아닌 쪽보다 항상 크다."""
    order = np.argsort(-probs)[:top_k]
    if len(order) == 0 or not_food >= probs[order[0]]:
        return None, []
    cands = [{"code": codes[i], "label": labels[i], "confidence": float(probs[i])}
             for i in order if probs[i] >= MIN_CANDIDATE]
    ok = bool(cands) and cands[0]["confidence"] >= threshold
    return (cands[0] if ok else None), cands
