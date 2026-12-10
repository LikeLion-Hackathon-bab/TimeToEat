# AI 호출 로그(ai_call)

Spring 이 AI 서버를 부를 때마다(사진 인식 food `/v1/infer`, 메뉴 추천 reco `/v1/recommend`) 로거 `ai_call` 로 한 줄을 남긴다.

```
ai_call service=food op=infer status=ok http=200 ms=840 model_version=siglip-base-patch16-256-multilingual@8952a4e+labels.1a2b3c4d+rules.2 article=12 decided=04017001 cands=3 items=2 attempt=1
ai_call service=food op=infer status=timeout http=- ms=15003 model_version=- article=13 decided=- cands=- items=- attempt=2
```

- `status`: `ok` | `http_4xx` | `http_5xx` | `timeout` | `error`(연결 실패 등). 실패는 WARN, 성공은 INFO.
- `attempt`: 같은 사진의 몇 번째 시도인지. 1 = 첫 시도, 2·3 = 서버 안 재시도(5초·30초 뒤), 4 = 재시도 큐. 큐 리스너 자체 재시도는 같은 번호로 찍힌다.
- `cands`: food 는 글쓴이에게 보일 후보 수, reco 는 추천 서버가 준 항목 수. `items`: food-clip 이 찾은 메뉴 수(예전 food-ai 는 0).
- 값이 없으면 `-`. 회원 id, 사진·서버 주소, 키는 넣지 않는다.
- AI 가 꺼져 있으면(`AI_OUTBOUND_KEY` 없음) 호출을 안 하니 줄도 없다. 줄을 끄려면 `AI_CALL_LOG_LEVEL=off`.

## 운영에서 보기

```bash
# 최근 1시간 실패만
docker logs --since 1h timetoeat-application 2>&1 | grep 'ai_call service=' | grep -v 'status=ok'

# 하루 요약: 서비스·상태별 건수, 평균·최대 지연
docker logs --since 24h timetoeat-application 2>&1 | grep -o 'ai_call service=.*' | awk '{delete v; for(i=2;i<=NF;i++){split($i,a,"=");v[a[1]]=a[2]} k=v["service"]" "v["status"]; n[k]++; ms[k]+=v["ms"]; if(v["ms"]>mx[k])mx[k]=v["ms"]} END{for(k in n) printf "%s n=%d avg_ms=%d max_ms=%d\n", k, n[k], ms[k]/n[k], mx[k]}' | sort
```

## 모델 버전별 채택률

인식 결과의 `model_version` 은 `meal_suggestion.model_version` 에도 남는다(`db/meal_suggestion_model_version.sql`, API 응답에는 없음). 글쓴이가 고른 코드가 1등 후보와 같으면 채택으로 본다.

```sql
SELECT model_version,
       COUNT(*) AS rows_total,
       SUM(status = 'CONFIRMED') AS confirmed,
       SUM(status = 'CONFIRMED' AND chosen_code = JSON_UNQUOTE(JSON_EXTRACT(candidates_json, '$[0].code'))) AS top1_chosen,
       SUM(status = 'DISMISSED') AS dismissed,
       ROUND(SUM(status = 'CONFIRMED' AND chosen_code = JSON_UNQUOTE(JSON_EXTRACT(candidates_json, '$[0].code')))
             / NULLIF(SUM(status <> 'PENDING'), 0), 3) AS top1_rate
FROM meal_suggestion
WHERE model_version IS NOT NULL
  AND created_at >= NOW() - INTERVAL 30 DAY
GROUP BY model_version
ORDER BY MIN(created_at);
```
