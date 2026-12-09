-- 알림 보관 기간 정리용 인덱스(TimeToEat #582). 서버를 새 버전으로 띄우기 전에 적용해도 되고, 뒤에 적용해도 된다.
-- 하루 한 번 보관 기간(읽은 알림 90일, 안 읽은 알림 180일)이 지난 알림을 500행씩 지운다(NotificationRetentionService).
-- 열 순서는 (category, is_read, created_at)이다. 읽은 알림만 지울 때 아직 남겨 둘 안 읽은 알림을 매번 다시 훑지 않게 한다.
-- created_at 하나만 색인하면 90~180일 된 안 읽은 알림을 500행마다 처음부터 다시 훑고 잠갔다.
-- 이름·열은 엔티티(Notification @Index idx_notification_retention)와 같다.
-- 이미 있으면 1061 오류가 나며, migrate.sh 는 건너뛴다. MySQL 8 InnoDB 에서 온라인으로 만든다(쓰기를 막지 않음).
-- 되돌리기: DROP INDEX idx_notification_retention ON notification;
CREATE INDEX idx_notification_retention ON notification (category, is_read, created_at);
