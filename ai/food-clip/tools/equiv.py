"""의존성(torch·transformers 등)을 올린 이미지가 예전 이미지와 같은 답을 내는지 본다. CI 에서 requirements.txt 가 바뀐 PR 에만 돈다.
위키미디어 공용 CC0 사진(tools/equiv-images.tsv, 메뉴 썸네일로 쓰는 사진)을 그때그때 받아 두 서버에 같은 바이트로 보낸다. 사진은 저장하지 않는다.
  python tools/equiv.py <예전 /v1/infer> <새 /v1/infer>
1등 후보가 모두 같고 후보 점수 차가 0.02 이하이면 통과. 정답(파일 앞 코드) 기준 1등·3등 안 정답률도 같이 찍는다."""
import io, sys, time, urllib.parse, urllib.request
from pathlib import Path

import requests
from PIL import Image

old_url, new_url = sys.argv[1], sys.argv[2]
UA = "BabMukDang-food-clip-equiv/1.0 (https://github.com/LikeLion-Hackathon-bab/TimeToEat) python-requests"
rows = [l.split("\t") for l in (Path(__file__).parent / "equiv-images.tsv").read_text(encoding="utf-8").splitlines()[1:] if l.strip()]


def fetch(name):
    url = "https://commons.wikimedia.org/wiki/Special:FilePath/" + urllib.parse.quote(name.replace(" ", "_")) + "?width=480"
    for wait in (0, 5, 15):
        time.sleep(wait)
        r = requests.get(url, headers={"User-Agent": UA}, timeout=30)
        if r.status_code == 200:
            b = io.BytesIO(); Image.open(io.BytesIO(r.content)).convert("RGB").save(b, "JPEG", quality=95)
            return b.getvalue()
    return None


def infer(url, jpg):
    r = requests.post(url, data={"user_id": "1"}, files={"image": ("a.jpg", jpg, "image/jpeg")}, timeout=60)
    r.raise_for_status()
    return r.json()


n = same_top1 = same_top3 = 0
worst = 0.0
hit = {"old": [0, 0], "new": [0, 0]}
for code, name in rows:
    jpg = fetch(name)
    time.sleep(1)
    if jpg is None:
        print("skip (download)", name)
        continue
    a, b = infer(old_url, jpg), infer(new_url, jpg)
    ca, cb = [c["code"] for c in a["candidates"]], [c["code"] for c in b["candidates"]]
    n += 1
    same_top1 += ca[:1] == cb[:1]
    same_top3 += ca == cb
    sa = {c["code"]: c["confidence"] for c in a["candidates"]}
    for c in b["candidates"]:
        if c["code"] in sa:
            worst = max(worst, abs(sa[c["code"]] - c["confidence"]))
    for k, cs in (("old", ca), ("new", cb)):
        hit[k][0] += cs[:1] == [code]
        hit[k][1] += code in cs
    if ca[:1] != cb[:1]:
        print("top1 differs", code, name, ca, cb)

print(f"images {n}/{len(rows)}, same top1 {same_top1}, same top3 list {same_top3}, max confidence diff {worst:.4f}")
for k in ("old", "new"):
    print(f"{k}: top1 correct {hit[k][0]}/{n}, top3 correct {hit[k][1]}/{n}")
ok = n >= len(rows) * 0.8 and same_top1 == n and worst <= 0.02
print("PASS" if ok else "FAIL")
sys.exit(0 if ok else 1)
