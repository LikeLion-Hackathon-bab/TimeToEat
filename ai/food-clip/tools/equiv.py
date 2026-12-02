"""새 이미지가 예전 이미지와 비슷한 답을 내는지 본다. CI 에서 의존성·코드·data/ 가 바뀐 PR 에만 돈다.
위키미디어 공용 CC0 사진(tools/equiv-images.tsv, 메뉴 썸네일로 쓰는 사진)을 그때그때 받아 두 서버에 같은 바이트로 보낸다. 사진은 저장하지 않는다.
  python tools/equiv.py <예전 /v1/infer> <새 /v1/infer> [--labels-only]
기본(의존성·코드가 바뀐 경우): 1등 후보가 모두 같고 후보 점수 차가 0.02 이하이면 통과.
--labels-only(data/labels.tsv·data/text_emb.npy 만 바뀐 경우): 메뉴가 늘면 비슷한 새 메뉴가 1등이 될 수 있어 1등이 같을 필요는 없다.
  대신 정답(파일 앞 코드) 기준 1등 정답 수와 3등 안 정답 수가 각각 사진 수의 5% 넘게 줄면 실패.
어느 쪽이든 사진을 80% 이상 받아야 하고, 1등·3등 안 정답 수를 같이 찍는다."""
import io, sys, time, urllib.parse, urllib.request
from pathlib import Path

import requests
from PIL import Image

args = [a for a in sys.argv[1:] if not a.startswith("--")]
labels_only = "--labels-only" in sys.argv[1:]
old_url, new_url = args[0], args[1]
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
enough = n >= len(rows) * 0.8
if labels_only:
    allowed = int(n * 0.05)
    drop1, drop3 = hit["old"][0] - hit["new"][0], hit["old"][1] - hit["new"][1]
    print(f"labels-only: correct drop top1 {drop1}, top3 {drop3}, allowed {allowed}")
    ok = enough and drop1 <= allowed and drop3 <= allowed
else:
    ok = enough and same_top1 == n and worst <= 0.02
print(("PASS" if ok else "FAIL") + (" (labels-only)" if labels_only else ""))
sys.exit(0 if ok else 1)
