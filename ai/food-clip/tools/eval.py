"""사진 폴더를 /v1/infer 에 보내 정확도와 지연을 잰다. 파일 이름 앞 8자리가 정답 메뉴 코드다(예: 01011001-480.webp).
  python tools/eval.py <사진 폴더> <결과.json> [http://localhost:8000/v1/infer]"""
import glob, io, json, os, sys, time
import requests
from PIL import Image

d, out = sys.argv[1], sys.argv[2]
url = sys.argv[3] if len(sys.argv) > 3 else "http://localhost:8000/v1/infer"
# 같은 메뉴가 코드 두 개로 있던 것(소머리국밥)은 labels.tsv 에 하나만 남겼다
ALIAS = {"04011009": "01015017"}
res = []
for f in sorted(glob.glob(os.path.join(d, os.environ.get("EVAL_GLOB", "*-480.webp")))):
    if "-v" in os.path.basename(f):  # 사진을 바꾼 메뉴(예: 01015015-v2)는 처음 사진만 써서 메뉴당 1장으로 맞춘다
        continue
    code = os.path.basename(f).split("-")[0]
    code = ALIAS.get(code, code)
    t = time.time()
    # 서버는 JPEG·PNG만 연다(Spring 이 다른 형식은 JPEG로 바꿔 보내는 것과 같게)
    b = io.BytesIO(); Image.open(f).convert("RGB").save(b, "JPEG", quality=95)
    r = requests.post(url, data={"user_id": "1"}, files={"image": ("a.jpg", b.getvalue(), "image/jpeg")}, timeout=30)
    j = r.json()
    res.append({"code": code, "status": r.status_code, "ms": int((time.time() - t) * 1000),
                "decided": (j.get("decided") or {}).get("code"), "dconf": (j.get("decided") or {}).get("confidence"),
                "cands": [c["code"] for c in j.get("candidates", [])], "infer_ms": j.get("inference_time_ms")})
json.dump(res, open(out, "w"), ensure_ascii=False)
n = len(res); ok = [x for x in res if x["status"] == 200]
dec = [x for x in ok if x["decided"]]; right = sum(x["decided"] == x["code"] for x in dec)
q = lambda a, p: sorted(a)[max(0, int(len(a) * p) - 1)]
print(f"n={n} ok={len(ok)}")
print(f"decided {len(dec)/n:.1%}, decided==truth {right/n:.1%} ({right}), wrong saved {len(dec)-right}, precision {right/max(1,len(dec)):.1%}")
print(f"top1 {sum(x['cands'][:1]==[x['code']] for x in ok)/n:.1%} top3 {sum(x['code'] in x['cands'][:3] for x in ok)/n:.1%}")
print(f"request ms p50 {q([x['ms'] for x in ok],.5)} p95 {q([x['ms'] for x in ok],.95)}; infer p50 {q([x['infer_ms'] for x in ok],.5)}")
