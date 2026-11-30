-- 알림 종류(notification.type) 일반 인덱스(TimeToEat #413). 서버를 새 버전으로 띄우기 전에 한 번 적용한다(ddl-auto=validate 는 인덱스를 만들지 않는다).
-- 회원 탈퇴 때 그 회원이 일으킨 알림을 종류별로 지운다. 인덱스가 없으면 표 전체를 훑으며 잠가, 그동안 다른 알림 저장이 기다린다.
-- 이름·열은 엔티티(Notification @Index idx_notification_type)와 같다. 이미 있으면 1061 오류가 나며, migrate.sh 는 건너뛴다.
-- MySQL 8 InnoDB 에서 온라인으로 만든다(쓰기를 막지 않음).
CREATE INDEX idx_notification_type ON notification (type);
