"""한 사진에서 메뉴 여러 개 찾기(items). numpy 만 쓴다. 인코딩은 app.py 의 SiglipEncoder 가 한다.

decided·candidates 는 지금처럼 전체 사진 1장으로 fooddecide 가 정한다. 여기서는 그 밖에 같이 찍힌 메뉴만 더 찾는다.
- 전체 사진 + 겹치는 2x2 창 4장(창 한 변은 사진 한 변의 60%)을 각각 softmax(메뉴+음식 아님)한다.
  창마다 1등 메뉴 하나에만 표를 준다. 음식 아님이 이긴 창은 버린다.
- 전체 사진의 패치 밀집 점수도 본다(MaskCLIP 방식: 마지막 층 패치 토큰을 풀링 head 에 하나씩 통과, 학습 없음).
  3x3 패치 평균마다 같은 softmax 를 한다. 인코딩을 더 하지 않는다.
- 메뉴 점수 = 창 확률/item_threshold 와 밀집 확률/dense_threshold 중 큰 값. 1 이상이면 넣는다.
- decided 메뉴가 맨 앞(main). 같은 대분류(코드 앞 2자리)는 하나만, 최대 max_items 개.
문턱은 실사진 멀티 dev 175장(사진 묶음 2-fold 교차검증)과 합성 모자이크 dev 에서만 골랐다. 정밀도 약 0.84."""
import json
from pathlib import Path

import numpy as np

DEFAULT = {
    "grid": 2, "win": 0.6,
    "item_threshold": 0.8,
    "dense": True, "dense_threshold": 0.97, "dense_pool": 3,
    "max_items": 4,
    "major_dedup": True,
    "side_policy": "keep",  # drop 이면 반찬류 대분류(side_majors)는 items 에서 뺀다
    "side_majors": ["08", "09", "11", "12", "13"],
}


def load_config(path):
    cfg = dict(DEFAULT)
    p = Path(path)
    if p.exists():
        cfg.update({k: v for k, v in json.loads(p.read_text(encoding="utf-8")).items() if not k.startswith("_")})
    return cfg


class MultiFood:
    def __init__(self, codes, labels, text_emb, neg_emb, scale, cfg):
        self.codes, self.labels, self.cfg, self.scale = codes, labels, cfg, scale
        self.index = {c: i for i, c in enumerate(codes)}
        self.major = np.array([c[:2] for c in codes])
        self.side = np.isin(self.major, cfg["side_majors"])
        self.allt = np.vstack([text_emb, neg_emb])
        self.n = len(codes)

    def windows(self, W, H):
        """겹치는 grid×grid 창의 픽셀 상자 (x0, y0, x1, y1). 전체 사진은 들어 있지 않다."""
        g, win = self.cfg["grid"], self.cfg["win"]
        if g <= 1:
            return []
        step = (1 - win) / (g - 1)
        out = []
        for i in range(g):
            for j in range(g):
                x0, y0 = j * step, i * step
                out.append((round(x0 * W), round(y0 * H), round((x0 + win) * W), round((y0 + win) * H)))
        return out

    def _probs(self, E):
        """여러 임베딩을 한꺼번에 softmax. (메뉴 확률 (N, 메뉴 수), 음식 아님 확률 합 (N,))"""
        E = E / np.linalg.norm(E, axis=1, keepdims=True)
        s = self.scale * (E @ self.allt.T)
        s = np.exp(s - s.max(1, keepdims=True))
        s /= s.sum(1, keepdims=True)
        return s[:, :self.n], s[:, self.n:].sum(1)

    def _votes(self, E, boxes, threshold, best):
        """상자마다 1등 메뉴에 표. best[메뉴] = (점수, 확률, 상자) 중 점수가 큰 것만 남긴다."""
        P, nf = self._probs(E)
        for k in range(len(E)):
            a = int(P[k].argmax())
            if nf[k] >= P[k, a]:
                continue
            s = P[k, a] / threshold
            if a not in best or s > best[a][0]:
                best[a] = (s, float(P[k, a]), boxes[k])

    def _dense_boxes(self, F, W, H):
        """패치 임베딩 (g*g, D) → k×k 패치 평균 임베딩과 그 픽셀 상자."""
        g = int(round(np.sqrt(len(F))))
        k = self.cfg["dense_pool"]
        F = F.reshape(g, g, -1)
        R, B = [], []
        for i in range(g - k + 1):
            for j in range(g - k + 1):
                R.append(F[i:i + k, j:j + k].mean((0, 1)))
                B.append((j * W / g, i * H / g, (j + k) * W / g, (i + k) * H / g))
        return np.asarray(R), B

    def items(self, emb, crop_embs, boxes, dense, size, orig_size, decided, top_code):
        """emb: 전체 사진 임베딩. crop_embs·boxes: 창 임베딩과 상자(size 기준). dense: 전체 사진 패치 임베딩 또는 None.
        size: 인코딩한 사진 크기, orig_size: 원본 크기(bbox 를 원본 픽셀로 바꿈). decided: fooddecide 결과(없으면 None).
        top_code: 1등 후보 코드(decided 가 없을 때 main 표시용). 음식 아닌 사진이면 부르지 않는다.
        돌려주는 값: [{code, label, confidence, bbox:[x, y, w, h], main}]"""
        c = self.cfg
        W, H = size
        sx, sy = orig_size[0] / W, orig_size[1] / H

        def px(b):
            x0, y0 = round(b[0] * sx), round(b[1] * sy)
            return [x0, y0, round(b[2] * sx) - x0, round(b[3] * sy) - y0]

        best = {}
        E = np.vstack([np.asarray(emb, np.float32)[None]] + ([np.asarray(crop_embs, np.float32)] if len(boxes) else []))
        self._votes(E, [(0, 0, W, H)] + list(boxes), c["item_threshold"], best)
        if c["dense"] and dense is not None:
            R, B = self._dense_boxes(np.asarray(dense, np.float32), W, H)
            self._votes(R, B, c["dense_threshold"], best)

        out, used = [], set()
        main_code = decided["code"] if decided else top_code
        if decided:
            out.append({"code": decided["code"], "label": decided["label"], "confidence": decided["confidence"],
                        "bbox": [0, 0, orig_size[0], orig_size[1]], "main": True})
            used.add(self.major[self.index[decided["code"]]])
        for a, (s, p, b) in sorted(best.items(), key=lambda t: -t[1][0]):
            if s < 1.0 or len(out) >= c["max_items"]:
                break
            code = self.codes[a]
            if decided and code == decided["code"]:
                continue
            if c["side_policy"] == "drop" and self.side[a]:
                continue
            if c["major_dedup"] and self.major[a] in used:
                continue
            used.add(self.major[a])
            out.append({"code": code, "label": self.labels[a], "confidence": p, "bbox": px(b), "main": code == main_code})
        return out
