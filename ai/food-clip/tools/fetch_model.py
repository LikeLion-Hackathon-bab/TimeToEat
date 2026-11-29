"""이미지 빌드 때 한 번 돈다. 고정한 리비전의 SigLIP 다국어 모델을 받아 이미지 쪽 가중치만 남긴다.
글자 쪽(약 1.1GB)은 서버에서 쓰지 않는다. 메뉴 문장 임베딩은 data/text_emb.npy 에 미리 들어 있다."""
import json, os, shutil, sys
from pathlib import Path

from safetensors import safe_open
from safetensors.torch import save_file

meta = json.loads(Path(sys.argv[1]).read_text(encoding="utf-8"))
out = Path(sys.argv[2])
src = Path(os.environ.get("FOOD_CLIP_SRC", ""))
if not (src / "model.safetensors").exists():
    from huggingface_hub import snapshot_download
    src = Path(snapshot_download(meta["model"], revision=meta["revision"],
                                 allow_patterns=["config.json", "model.safetensors", "preprocessor_config.json"]))
out.mkdir(parents=True, exist_ok=True)
tensors = {}
with safe_open(src / "model.safetensors", framework="pt") as f:
    for k in f.keys():
        if k.startswith("vision_model."):
            tensors[k] = f.get_tensor(k)
save_file(tensors, out / "model.safetensors", metadata={"format": "pt"})
cfg = json.loads((src / "config.json").read_text())
vcfg = dict(cfg["vision_config"], model_type="siglip_vision_model", architectures=["SiglipVisionModel"])
(out / "config.json").write_text(json.dumps(vcfg, indent=2))
pre = src / "preprocessor_config.json"
if pre.exists():
    shutil.copy(pre, out / "preprocessor_config.json")
else:
    shutil.copy(os.environ["FOOD_CLIP_PREPROC"], out / "preprocessor_config.json")
print("vision tensors", len(tensors), "->", out)
