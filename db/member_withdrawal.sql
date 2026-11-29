-- 회원 탈퇴 기록(TimeToEat#333). 개인정보는 두지 않는다. member_status.sql 다음에 적용한다.
-- 새 DB는 Hibernate가 만들므로 필요 없다(적용해도 무해). 여러 번 실행해도 결과가 같다.
-- kakao_user_id 는 카카오 연결 끊기를 마칠 때까지만 들고 있다가 지운다.
-- 어드민 키(KAKAO_ADMIN_KEY)가 아직 없으면 지우지 않고 기다린다. 키를 넣으면 다음 주기에 끊고 지운다.
CREATE TABLE IF NOT EXISTS member_withdrawal (
    member_id         BIGINT      NOT NULL,
    reason            VARCHAR(30) NULL,
    withdrawn_at      DATETIME(6) NOT NULL,
    cleanup_done_at   DATETIME(6) NULL,
    cleanup_attempts  INT         NOT NULL DEFAULT 0,
    kakao_user_id     VARCHAR(64) NULL,
    kakao_attempts    INT         NOT NULL DEFAULT 0,
    kakao_unlinked_at DATETIME(6) NULL,
    PRIMARY KEY (member_id)
);
-- 확인: SELECT COUNT(*) FROM member_withdrawal WHERE cleanup_done_at IS NULL;  → 정리 대기 수
-- 되돌리기: 앱만 이전 버전으로. 표를 지우면 탈퇴 이유 통계와 정리 대기 기록이 사라진다.
