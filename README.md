# 🍚 밥먹댕(TimeToEat) 🍴 – 멋사대학 13기 해커톤 (전체 참가 247팀 중 백분위 약 16%로 본선 진출)

> **대학가 혼밥/불규칙 식사 문제를 지역 상권과 연결해 해결하는 소셜 미식·약속 플랫폼**  
> 사진 한 장으로 **AI 음식 인식**, **취향 온보딩**, **친구 식사상태 공유**, **실시간 약속/리워드**까지 한 흐름으로 연결합니다.

---
<img width="819" height="462" alt="image" src="https://github.com/user-attachments/assets/c904eafb-fc97-4eee-be22-fd9052331326" />
<img width="818" height="460" alt="image" src="https://github.com/user-attachments/assets/a9d19138-3701-473d-b95d-54ebb968a738" />
<img width="822" height="462" alt="image" src="https://github.com/user-attachments/assets/cef90b8c-1e9d-4849-b471-6c1b84288be8" />
<img width="814" height="461" alt="image" src="https://github.com/user-attachments/assets/21ff88ff-4845-4a60-8d4d-3e6ecc0b7a00" />
<img width="813" height="457" alt="image" src="https://github.com/user-attachments/assets/6c94579a-bc93-48a9-8a41-b07987769d66" />
<img width="815" height="459" alt="image" src="https://github.com/user-attachments/assets/2fb7c23d-fdd7-40b6-a8fb-dce9d9797899" />
<img width="813" height="456" alt="image" src="https://github.com/user-attachments/assets/2905d1bc-f7e9-4314-a5a3-b6839875208b" />
<img width="816" height="450" alt="image" src="https://github.com/user-attachments/assets/e01502ba-ce96-4e5f-874f-1d1b440fb428" />
---

### 1) 서비스 소개
**밥먹댕**은 친구들과 **식사상태(배고픔/식사완료) 공유**, **사진 기반 AI 음식 인식**으로 섭취 기록을 자동화하고, **취향 온보딩/추천**으로 **같이 먹기 좋은 메뉴와 가게를 제안**합니다. 더불어 **오프피크 쿠폰/챌린지**로 지역 상권과 사용자를 연결해 **건강한 루틴**과 **지역경제 활성화**를 동시에 지향합니다.

### 2) 핵심 기능 및 해결 방식
- **AI 음식 인식**: 사진 업로드 → 인퍼런스(백엔드 저장/집계), **최근 N일 조회 코드 API**로 중복 메뉴를 사용자가 다시 먹고 싶은지 조사 후 추천 
- **취향 온보딩/요약**: 선호·비선호·알레르기 저장/조회  
- **친구 식사상태 & 피드**: 24h 홈 피드, 댓글/좋아요, **HUNGRY 필터**  
- **실시간 약속**: 웹소켓(별도 컨테이너)과 연동  
- **리워드/쿠폰/추천인**: 챌린지 보상, 쿠폰 사용, 추천 코드 발급/교환  
- **보안/운영**: Kakao OAuth2 + JWT, Docker + MySQL/Redis/RabbitMQ, GitHub Actions CI/CD

### 3) AI 활용과 실행 전략
- **역할**: (1) 음식 분류·기록 자동화, (2) 취향 기반 추천, (3) **최근 N일 조회**로 식단 다양화  
- **설계**: `WebClient` 타임아웃/재시도, `X-AI-KEY` 검증, 실패 시 메시지큐 기반 보강  
- **실행**: (단기) 캠퍼스 상권 오프피크 쿠폰 제휴 → (중기) 추천·가게 매칭 정교화 → (장기) 건강 루틴/로열티

### 4) 아키텍처 & 코드 스타일
- **레이어 분리**: Controller → Service(**Command/Query**) → Repository → Entity/DTO  
- **DTO 규칙**: 요청 DTO = Bean Validation + `toEntity()` / 응답 DTO = `from(Entity)`  
- **응답 래퍼**: `ApiResponse<T>` / 도메인별 `ErrorCode`  
- **JPA Auditing**: `BaseTimeEntity` 상속으로 `createdAt/updatedAt` 자동 관리

-------
## 🧑 역할
### 최강                                                                                                                                                     
                                                                                                                                                                                   
서버 아키텍처 설계 및 구축                                                                                                                                                       
- 프로젝트 구조 설계                                                                                                                                      
- Docker Compose 기반 배포 환경 구축                                                                                                                                             
- GitHub Actions CI/CD 파이프라인 구성                                                                                                                                           
                                                                                                                                                                                 
카카오 OAuth2 로그인 및 JWT 회원관리 구현                                                                                                                                        
- 카카오 OAuth2 로그인 연동 (global/auth/oauth2/)                                                                                                                                
- JWT Access/Refresh Token 발급 및 검증                                                                                                                                          
- Security Filter Chain 구성                                                                                                                                                     
                                                                                                                                                                                 
공고(Post) 도메인 - 밥약속 모집 기능 구현                                                                                                                                        
- Post CRUD API 및 상태 관리                                                                                                                                       
- 공고 이벤트 처리                                                                                                                                  
- 매칭 서비스 구현                                                                                                                                                               
                                                                                                                                                                                 
초대(Invitation) 도메인 구현                                                                                                                                                     
- 초대 보내기/수락/거절 기능                                                                                                                                                     
- WebSocket 알림 연동
                                                                                                                                                            
참여(Participation) / 계획(Plans) 도메인 구현

<br>

### 김성휘

피드(Article) 및 좋아요 기능 구현                                                                                                                                                
  - 게시글 CRUD API                                                                                                                                                                
  - 홈 피드 조회 (24시간 이내)                                                                                                                                                     
  - 좋아요 토글 기능                                                                                                                                                               
                                                                                                                                                                                   
  댓글 기능 구현                                                                                                                                                                   
  - 댓글/대댓글 작성                                                                                                                                                               
  - 권한 검증 및 Cascade 삭제                                                                                                                                                      
                                                                                                                                                                                   
  AI 연동 기능 구현                                                                                                                                                                
  - AI 사진 추론 게이트웨이 (infra/ai/)                                                                                                                                            
  - 재시도 메커니즘                                                                                                                                                                
                                                                                                                                                                                   
  프로필 관리 및 온보딩 기능 구현                                                                                                                                                  
  - 프로필 조회/수정 API                                                                                                                                                           
  - 온보딩 통합 (프로필 + 선호도)                                                                                                                                                  
                                                                                                                                                                                   
  음식 선호도(Preference) 기능 구현                                                                                                                                                
  - 선호/비선호/알레르기 저장                                                                                                                                                      
  - 음식 코드 관리

                      
  챌린지(Challenge) / 쿠폰(Coupon) / 추천 코드(Referral) 기능 구현

### 사진 주소 허용 호스트

`AI_IMAGE_ALLOWED_HOSTS`에는 사진을 올리는 CloudFront 도메인과 S3 버킷 호스트를 쉼표로 넣는다(예: `dxxxx.cloudfront.net,<버킷>.s3.ap-northeast-2.amazonaws.com`). 게시물 사진·프로필 사진 주소를 저장할 때와 AI가 게시물 사진을 내려받을 때 이 호스트의 https 주소만 받는다. 지금 프로필 사진(카카오 기본 사진 등)을 그대로 다시 보내는 것은 허용한다. 새 프로필 사진은 내가 올린 `profiles/{내 회원 번호}/` 주소만 받고, 글 사진에 업로드 경로(`articles/…`, `profiles/…`)가 있으면 `articles/{내 회원 번호}/` 만 받는다. 비워 두면 https인지만 확인하고, 운영 프로필에서는 시작할 때 WARN 로그를 남긴다.

### AI 호출 로그

AI 서버 호출마다 `ai_call` 한 줄이 남는다. 보는 법과 하루 요약 명령은 [docs/ai-call-log.md](docs/ai-call-log.md). `model_version`(사진 인식 모델 버전)이 들어간 버전부터는 서버 배포 전에 `db/meal_suggestion_model_version.sql`을 한 번 적용한다(`meal_suggestion_manual.sql` 뒤, 열이 있으면 건너뜀). 같이 먹은 메뉴(extras)가 들어간 버전부터는 그 뒤에 `db/meal_suggestion_extras.sql`, `db/meal_extra.sql`을 이 순서로 서버 배포 전에 적용한다(있으면 건너뜀). SQL보다 서버를 먼저 올리면 스키마 검증에서 서버가 뜨지 않는다.

### 공고 대기실 연결

`SOCKET_BASE_URL`은 Spring에서 접근할 수 있는 Socket 서버 주소다. 서버 간 키는 방향별로 둔다. `SOCKET_TO_SPRING_KEY`(Socket이 결과 저장 때 보내고 Spring이 검사)와 `SPRING_TO_SOCKET_KEY`(Spring이 방 준비·나가기·사진 삭제 때 보내고 Socket이 검사)를 두 서버에 같은 값으로 설정한다. 새 값이 없으면 예전 `ROOM_RESULT_KEY` 하나를 대신 쓰고, 받는 쪽은 `ROOM_RESULT_KEY`가 남아 있는 동안 그것도 받는다. 새 키는 받는 쪽이 먼저 알아야 한다. 운영은 두 컨테이너가 같은 `.env` 를 읽으므로 이 순서로 넣는다: (1) 두 서버 코드 배포(순서 무관, 아직 새 키 없음) (2) `SPRING_TO_SOCKET_KEY` 추가 → Socket 을 먼저 다시 만들고(`up -d`) 그다음 Spring (3) `SOCKET_TO_SPRING_KEY` 추가 → Spring 을 먼저, 그다음 Socket (4) `ROOM_RESULT_KEY` 삭제 → 순서 무관. 두 키를 한 번에 넣고 한쪽만 먼저 다시 띄우면 그 사이 한 방향이 403 이다(Spring→Socket 403 은 대기실 준비 메시지가 다시 시도 없이 dead-letter 로 가고, Socket→Spring 403 은 결과 저장 실패). 웹 클라이언트에는 배포하지 않는다. 기존 DB는 서버 배포 전에 `db/confirmed_meeting.sql`, `db/notification.sql`, `db/invitation_cancel.sql`, `db/post_close_reason.sql`을 차례로 한 번씩 적용한다. 글 작성 키(Idempotency-Key)가 들어간 버전부터는 `db/article_idempotency_key.sql`도 서버 배포 전에 먼저 적용한다(열이 비어도 되는 값이라 예전 서버도 그대로 돈다). 직접 입력 음식(customLikedFoods·customDislikedFoods)이 들어간 버전부터는 `db/member_custom_food.sql`도 서버 배포 전에 먼저 적용한다(새 표라 예전 서버도 그대로 돈다). 친구 요청이 들어간 버전부터는 `db/notification_type_varchar.sql`, `db/friend_unlink.sql`, `db/report_block.sql`, `db/friend_request.sql`을 이 순서로 서버 배포 전에 적용한다. 알림 type 열이 아직 ENUM인 DB만 `db/notification_friend_types.sql`을 더 적용한다(VARCHAR면 아무것도 안 한다). 운영 프로필은 시작 시 스키마를 검증한다. 빈 검증용 DB에서만 `SPRING_JPA_HIBERNATE_DDL_AUTO=create`로 초기화한다.

프론트 주소가 다른 환경은 `CLIENT_LOGIN_REDIRECT`에 로그인 후 돌아갈 홈 URL을 설정한다. `AUTH_COOKIE_DOMAIN`은 기본이 빈 값(호스트 전용 쿠키)이다. Client와 API가 같은 상위 도메인을 쓸 때만 그 도메인을 넣는다. `AUTH_COOKIE_SAMESITE`(refresh 쿠키 SameSite)는 기본 `Lax`다. 운영 Client는 Vercel rewrite로 API를 같은 출처에서 부르므로 Lax로 동작하고, 다른 사이트에서 보낸 로그아웃·갱신 POST에는 쿠키가 실리지 않는다. Client가 다른 사이트 주소에서 API를 직접 부르는 환경만 `None`으로 둔다. 운영 Client 주소는 `CORS_ALLOWED_ORIGINS`에 넣는다.
