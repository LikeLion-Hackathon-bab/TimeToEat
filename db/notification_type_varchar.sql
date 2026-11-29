-- 알림 종류(notification.type)를 ENUM에서 VARCHAR(32)로 바꾼다(TimeToEat #327). 서버를 새 버전으로 띄우기 전에 한 번 적용한다(ddl-auto=validate).
-- ENUM이면 종류를 하나 더할 때마다 전체 목록을 ALTER로 다시 써야 하고, 여러 PR이 각자 목록을 쓰면 나중 파일이 앞 값을 지운다.
-- 이 파일 뒤로는 Java enum(NotificationType)에 값만 더하면 된다. 기존 행의 문자열 값은 그대로 남는다.
-- 형식은 Hibernate 6(MySQL 8)이 엔티티(@JdbcTypeCode VARCHAR, length 32)에서 만드는 DDL과 같다. 다시 실행해도 같은 결과다.
ALTER TABLE notification MODIFY COLUMN type VARCHAR(32) NOT NULL;
