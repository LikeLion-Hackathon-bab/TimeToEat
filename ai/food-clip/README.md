# food-clip

메뉴 사진을 보고 메뉴 코드를 돌려주는 서버입니다. 예전 `gosua/food-ai:1.3.4`(YOLOv3) 자리에 그대로 끼웁니다. 주소, 요청, 응답 형식이 같아서 Spring은 바꾸지 않습니다.

- 모델: `google/siglip-base-patch16-256-multilingual` (Apache-2.0), 리비전 고정(`data/meta.json`). 라이선스와 파생물 고지는 `NOTICE`, `LICENSE-MODEL-APACHE-2.0.txt`
- 방식: 제로샷. 메뉴 399개마다 한국어 이름과 영어 설명으로 문장을 만들어 미리 임베딩해 두고(`data/text_emb.npy`), 사진 임베딩과 가장 가까운 메뉴를 고릅니다. 학습은 하지 않습니다.
- 결정: 1등 확률이 0.5 이상일 때만 `decided`를 채웁니다. Spring은 `decided`만 식사 기록에 저장합니다.
- 서버에는 이미지 쪽 가중치(약 370MB)만 들어갑니다. CPU 2개로 1장 약 0.24초, 메모리 약 400MiB.

## 메뉴 사진 398장 측정 (메뉴당 1장, CPU 2개)

| | 예전 food-ai | food-clip |
|---|---|---|
| 1등이 정답 | 27% | 42% |
| 3등 안에 정답 | 29% | 66% |
| 식사 기록에 맞게 저장 | 87장 (22%) | 120장 (30%) |
| 식사 기록에 틀리게 저장 | 66장 | 57장 |
| 1장 처리 p50 | 0.8초 | 0.24초 |
| 메모리 | 706MiB | 395MiB |

사진은 앱 메뉴 썸네일(위키미디어 공용 실사진)이라 실제 사용자 사진과 다를 수 있습니다. 측정: `python tools/eval.py <사진 폴더> out.json http://localhost:8000/v1/infer`

## 메뉴를 바꿀 때

`data/labels.tsv`(코드, 이름, 영어 설명)를 고치고 `tools/build_text_emb.py`로 `data/text_emb.npy`를 다시 만듭니다.

## 되돌리기

compose의 `food-ai` 서비스를 `image: gosua/food-ai:1.3.4`로 바꾸고 `docker compose up -d food-ai`.
