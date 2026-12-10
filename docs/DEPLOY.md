# 배포 설정

운영 서버(Docker Compose)에 넣는 환경 변수와 DB 반영 방법이에요. 값은 서버 `.env` 에 넣고, Spring과 Socket 컨테이너가 같은 `.env` 를 읽어요.

## 1. 환경 변수

### 사진 주소

| 변수 | 기본값 | 설명 |
|---|---|---|
| `AI_IMAGE_ALLOWED_HOSTS` | 빈 값 | 사진을 올리는 CloudFront 도메인과 S3 버킷 호스트를 쉼표로 넣어요. 예: `dxxxx.cloudfront.net,<버킷>.s3.ap-northeast-2.amazonaws.com` |

- 게시물·프로필 사진 주소를 저장할 때와 AI가 게시물 사진을 내려받을 때 이 호스트의 https 주소만 받아요.
- 지금 쓰는 프로필 사진(카카오 기본 사진 등)을 그대로 다시 보내는 것은 받아요.
- 새 프로필 사진은 내가 올린 `profiles/{내 회원 번호}/` 주소만 받아요. 글 사진에 업로드 경로(`articles/…`, `profiles/…`)가 있으면 `articles/{내 회원 번호}/` 만 받아요.
- 비워 두면 https인지만 봐요. 운영 프로필에서는 시작할 때 WARN 로그를 남겨요.

### Socket 서버 연결

| 변수 | 기본값 | 설명 |
|---|---|---|
| `SOCKET_BASE_URL` | `http://socket:3000` | Spring에서 닿는 Socket 서버 주소 |
| `SOCKET_TO_SPRING_KEY` | 빈 값 | Socket이 방 결과를 저장할 때 보내고 Spring이 검사하는 키 |
| `SPRING_TO_SOCKET_KEY` | 빈 값 | Spring이 방 준비·나가기·사진 삭제를 부를 때 보내고 Socket이 검사하는 키 |
| `ROOM_RESULT_KEY` | 빈 값 | 예전 키 하나. 위 두 키가 없으면 대신 쓰고, 받는 쪽은 이 값이 남아 있는 동안 이것도 받아요 |

- 방향별 키는 두 서버에 같은 값으로 넣어요.
- 웹 클라이언트에는 넣지 않아요.
- 예전 `ROOM_RESULT_KEY` 에서 방향별 키로 옮기는 순서는 아래 4장에 있어요.

### 로그인 쿠키·CORS

| 변수 | 기본값 | 설명 |
|---|---|---|
| `CLIENT_LOGIN_REDIRECT` | `https://bab-muk-dang-client.vercel.app/` | 로그인 뒤 돌아갈 Client 홈 주소. 프론트 주소가 다르면 꼭 넣어요 |
| `CORS_ALLOWED_ORIGINS` | 빈 값 | 기본 목록에 더할 Client 주소(쉼표, `*` 안 받음). 운영 Client 주소를 넣어요 |
| `AUTH_COOKIE_DOMAIN` | 빈 값 | 비면 호스트 전용 쿠키. Client와 API가 같은 상위 도메인을 쓸 때만 그 도메인을 넣어요 |
| `AUTH_COOKIE_SAMESITE` | `Lax` | refresh 쿠키 SameSite. `Strict`·`Lax`·`None` |

- 운영 Client는 Vercel rewrite로 API를 같은 출처에서 불러서 `Lax` 로 돌아가요. 다른 사이트에서 보낸 로그아웃·갱신 POST에는 쿠키가 실리지 않아요.
- Client가 다른 사이트 주소에서 API를 바로 부르는 환경만 `None` 으로 둬요.

## 2. DB 반영

- 운영 프로필은 시작할 때 스키마를 검증해요(`ddl-auto=validate`). 스키마가 안 맞으면 서버가 뜨지 않아요.
- `db/*.sql` 은 배포할 때 서버의 `deploy.sh` 가 `migrate.sh` 로 적용해요. 적용 순서는 `migrate.sh` 옆 `ORDER` 파일이 정해요. 이미 적용된 파일은 상태를 보고 건너뛰어요.
- 새 `db/*.sql` 을 만들면 GitHub Actions **Server ops** 의 `order-add` 로 파일 이름을 `ORDER` 맨 아래에 더해요. 빠지면 `migrate.sh` 가 멈춰요.
- 예: 사진 인식 모델 버전(`model_version`)이 들어간 버전은 `db/meal_suggestion_model_version.sql` 이 `meal_suggestion_manual.sql` 뒤에 있어야 해요(열이 있으면 건너뜀). 같이 먹은 메뉴(extras)가 들어간 버전은 그 뒤에 `db/meal_suggestion_extras.sql`, `db/meal_extra.sql` 이 이 순서로 있어야 해요. SQL보다 서버가 먼저 올라가면 스키마 검증에서 서버가 뜨지 않아요.
- 빈 검증용 DB에서만 `SPRING_JPA_HIBERNATE_DDL_AUTO=create` 로 초기화해요. 운영에서는 쓰지 않아요.

## 3. AI 호출 로그

AI 서버 호출마다 `ai_call` 한 줄이 남아요. 보는 법과 하루 요약 명령은 [ai-call-log.md](ai-call-log.md)에 있어요.

## 4. 서버 간 키 옮기기 (한 번만 하는 일)

`ROOM_RESULT_KEY` 하나를 쓰던 서버에 방향별 키를 넣는 순서예요. 새 키는 받는 쪽이 먼저 알아야 해요. 두 컨테이너가 같은 `.env` 를 읽으므로 이 순서로 넣어요.

1. 두 서버 코드 배포(순서 상관없음, 아직 새 키 없음)
2. `SPRING_TO_SOCKET_KEY` 추가 → Socket을 먼저 다시 만들고(`up -d`) 그다음 Spring
3. `SOCKET_TO_SPRING_KEY` 추가 → Spring을 먼저, 그다음 Socket
4. `ROOM_RESULT_KEY` 삭제 → 순서 상관없음

두 키를 한 번에 넣고 한쪽만 먼저 다시 띄우면 그 사이 한 방향이 403이에요. Spring→Socket 403이면 대기실 준비 메시지가 다시 시도 없이 dead-letter로 가고, Socket→Spring 403이면 결과 저장이 실패해요.

운영은 1번까지 끝났어요(2026-12-10). 2~4번을 마치면 이 장은 지워도 돼요.
