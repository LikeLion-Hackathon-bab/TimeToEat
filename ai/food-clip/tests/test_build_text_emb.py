"""tools/build_text_emb.py 의 text_features 시험. torch 없이 가짜 모델·토크나이저로 돈다."""
import sys
from contextlib import contextmanager
from pathlib import Path
from types import SimpleNamespace

import numpy as np

sys.path.insert(0, str(Path(__file__).resolve().parents[1] / "tools"))
import build_text_emb as b  # noqa: E402


class T:
    """torch 텐서 흉내."""
    def __init__(self, a):
        self.a = np.asarray(a, dtype=np.float32)

    def numpy(self):
        return self.a


def _normalize(t, dim=-1):
    return T(t.a / np.linalg.norm(t.a, axis=dim, keepdims=True))


FAKE_TORCH = SimpleNamespace(no_grad=contextmanager(lambda: (yield)),
                             nn=SimpleNamespace(functional=SimpleNamespace(normalize=_normalize)))


class Proc:
    """transformers 5 SiglipTokenizer 처럼 attention_mask 도 낸다."""
    def __call__(self, text, **kw):
        assert kw["padding"] == "max_length" and kw["max_length"] == 64
        ids = np.ones((len(text), 64), np.int64)
        return {"input_ids": ids, "attention_mask": np.zeros_like(ids)}


class Model:
    def __init__(self, wrap):
        self.wrap = wrap
        self.calls = []

    def get_text_features(self, input_ids=None, attention_mask=None, **kw):
        self.calls.append(attention_mask)
        f = T(np.tile([3.0, 4.0], (len(input_ids), 1)))
        # transformers 5: 출력 객체(pooler_output), 4.x: 텐서
        return SimpleNamespace(pooler_output=f) if self.wrap else f


def test_output_object_and_tensor_both_work():
    for wrap in (True, False):
        out = b.text_features(Model(wrap), Proc(), ["a", "b"], FAKE_TORCH)
        assert out.shape == (2, 2)
        assert np.allclose(out, [[0.6, 0.8], [0.6, 0.8]])


def test_attention_mask_is_not_passed():
    # 지금 text_emb.npy 는 패딩까지 본 입력으로 만들었다. mask 를 넘기면 코사인 0.37 까지 달라진다.
    m = Model(True)
    b.text_features(m, Proc(), ["a"], FAKE_TORCH)
    assert m.calls == [None]
