-- 알림 설정(회원당 1행). 행이 없으면 서버가 기본값(모두 켬, 방해 금지 꺼짐 22:00~08:00)으로 본다.
-- 서버를 새 버전으로 띄우기 전에 한 번 적용한다(ddl-auto=validate). 광고성 알림 동의는 여기 두지 않는다(약관 동의 표).
CREATE TABLE IF NOT EXISTS notification_setting (
    member_id BIGINT NOT NULL,
    push_enabled BIT(1) NOT NULL,
    activity_enabled BIT(1) NOT NULL,
    meal_enabled BIT(1) NOT NULL,
    benefit_enabled BIT(1) NOT NULL,
    news_enabled BIT(1) NOT NULL,
    quiet_enabled BIT(1) NOT NULL,
    quiet_start TIME(6) NOT NULL,
    quiet_end TIME(6) NOT NULL,
    created_at DATETIME(6) NOT NULL,
    updated_at DATETIME(6) NOT NULL,
    PRIMARY KEY (member_id)
);
