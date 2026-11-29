"""이미지 임베딩과 메뉴 문장 임베딩으로 메뉴 후보와 결정을 만든다. torch 없이 numpy 만 쓴다."""
import numpy as np

UNKNOWN = "00000000"


def softmax_scores(image_emb: np.ndarray, text_emb: np.ndarray, scale: float) -> np.ndarray:
    v = image_emb / np.linalg.norm(image_emb)
    s = (text_emb @ v) * scale
    s = np.exp(s - s.max())
    return s / s.sum()


def decide(probs: np.ndarray, codes, labels, top_k: int = 3, threshold: float = 0.5):
    """top_k 후보를 돌려주고, 1등 확률이 threshold 이상일 때만 decided 를 채운다.
    398장 측정에서 0.5 는 정답 30%·오답 58건으로, 예전 모델(정답 22%·오답 66건)보다 둘 다 낫다."""
    order = np.argsort(-probs)[:top_k]
    cands = [{"code": codes[i], "label": labels[i], "confidence": float(probs[i])} for i in order]
    decided = cands[0] if cands and cands[0]["confidence"] >= threshold else None
    return decided, cands
