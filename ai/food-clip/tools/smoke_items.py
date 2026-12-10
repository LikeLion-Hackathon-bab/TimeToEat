"""CI 스모크: 실제 모델 /v1/infer 응답이 여러 메뉴 경로(2x2 창 + 패치 점수, multifood.py)를 탔는지 본다.
  python tools/smoke_items.py <응답 json 파일> food|notfood <원본 가로> <원본 세로>
food: candidates 가 1개 이상이고 items 도 1개 이상이어야 한다. items 는 app._run 에서 창 4장을 인코딩한 뒤
  MultiFood.items 에서만 나오므로, items 가 있으면 창 경로가 실제로 돈 것이다.
  item 마다 code·label·confidence·bbox·main 이 있고 bbox 는 원본 픽셀 안이다. decided 가 있으면 items[0] 이 그 메뉴(main, 사진 전체)다.
notfood: candidates·items 가 모두 비어 있다(음식 아닌 사진은 창을 인코딩하지 않는다).
model_version 이 multi.off 로 끝나면(FOOD_CLIP_MULTI=0) 실패한다."""
import json
import sys

MAX_ITEMS = 4


def check(resp, kind, w, h):
    """틀린 점 목록. 비어 있으면 통과."""
    errs = []
    cands, items = resp.get("candidates") or [], resp.get("items")
    if not isinstance(items, list):
        return ["items 가 없다(여러 메뉴 응답이 아님)"]
    mv = resp.get("model_version") or ""
    if not mv or mv.endswith("multi.off"):
        errs.append(f"model_version 이 여러 메뉴 켜짐이 아니다: {mv!r}")
    if kind == "notfood":
        if cands or items:
            errs.append(f"음식 아닌 사진인데 candidates={len(cands)} items={len(items)}")
        return errs
    if not cands:
        return errs + ["음식 사진인데 candidates 가 비었다(모델이 음식 아님으로 봄)"]
    if not items:
        return errs + ["음식 사진인데 items 가 비었다(창 경로가 결과를 내지 않음)"]
    if len(items) > MAX_ITEMS:
        errs.append(f"items 가 {len(items)}개(최대 {MAX_ITEMS})")
    codes = [i.get("code") for i in items]
    if len(set(codes)) != len(codes):
        errs.append(f"items 코드가 겹친다: {codes}")
    for i in items:
        if not i.get("code") or not i.get("label"):
            errs.append(f"code·label 없음: {i}")
        c = i.get("confidence")
        if not isinstance(c, (int, float)) or not 0 <= c <= 1:
            errs.append(f"confidence 가 0~1 이 아님: {i}")
        if not isinstance(i.get("main"), bool):
            errs.append(f"main 이 bool 이 아님: {i}")
        b = i.get("bbox")
        if not (isinstance(b, list) and len(b) == 4 and all(isinstance(v, int) for v in b)):
            errs.append(f"bbox 가 정수 4개가 아님: {i}")
            continue
        x, y, bw, bh = b
        if x < 0 or y < 0 or bw <= 0 or bh <= 0 or x + bw > w or y + bh > h:
            errs.append(f"bbox 가 원본 {w}x{h} 밖: {b}")
    decided = resp.get("decided")
    if decided:
        first = items[0]
        if first.get("code") != decided.get("code") or first.get("main") is not True or first.get("bbox") != [0, 0, w, h]:
            errs.append(f"decided 가 있으면 items[0] 이 그 메뉴(main, 사진 전체)여야 한다: decided={decided.get('code')} items[0]={first}")
    return errs


def main(argv):
    path, kind, w, h = argv[1], argv[2], int(argv[3]), int(argv[4])
    resp = json.load(open(path, encoding="utf-8"))
    errs = check(resp, kind, w, h)
    items = resp.get("items") or []
    print(f"{kind}: candidates={len(resp.get('candidates') or [])} items={len(items)} "
          f"decided={(resp.get('decided') or {}).get('code')} codes={[i.get('code') for i in items]} "
          f"ms={resp.get('inference_time_ms')}")
    for e in errs:
        print("FAIL", e)
    return 1 if errs else 0


if __name__ == "__main__":
    sys.exit(main(sys.argv))
