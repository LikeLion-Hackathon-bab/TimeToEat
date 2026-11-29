-- F25 알림 종류 추가(기획 문서 §14.2 일반 알림 14행). db/notification.sql 을 이미 적용한 DB에 한 번 적용한다.
-- 값을 더하는 변경이다. 기존 행의 문자열 값은 그대로 남고, 다시 실행해도 같은 결과(멱등)다(값 순서가 바뀌어 MySQL이 테이블을 다시 쓰지만 알림 테이블은 작다).
-- 새 DB는 db/notification.sql 에 같은 목록이 이미 있으므로 이 파일이 필요 없다(적용해도 무해).
-- 열이 아직 ENUM일 때만 바꾼다(#412). notification_type_varchar.sql(#327)이 VARCHAR로 바꾼 뒤에 다시 돌면
-- ENUM으로 되돌려 버리고, 목록에 없는 종류의 행이 있으면 실패해 배포가 멈춘다.
-- 친구 요청 알림 값(#352)이 이미 들어 있는 ENUM도 건너뛴다. 아래 목록으로 다시 쓰면 그 값이 지워진다.
SET @is_enum := (SELECT COUNT(*) FROM information_schema.COLUMNS
                 WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'notification' AND COLUMN_NAME = 'type' AND DATA_TYPE = 'enum'
                   AND INSTR(COLUMN_TYPE, '''FRIEND_REQUEST_') = 0);
SET @ddl := IF(@is_enum = 1,
  'ALTER TABLE notification MODIFY COLUMN type ENUM(''ANNOUNCEMENT_JOINED'',''AREA_NEWS'',''CHALLENGE_ACHIEVED'',''COMMENT_CREATED'',''COMMERCIAL_NEWS'',''COUPON_ISSUED'',''DISCOUNT_NEWS'',''INVITATION_ACCEPTED'',''INVITATION_REJECTED'',''INVITATION_SENT'',''MATCHING_COMPLETED'',''MEAL_NEWS'',''MEETING_CONFIRMED'',''MEETING_COORDINATING'',''MEETING_REMINDER'',''POST_LIKED'',''POST_TAGGED'',''REFERRAL_ACTIVITY'',''REPLY_CREATED'',''SCHOOL_NEWS'') NOT NULL',
  'DO 0');
PREPARE stmt FROM @ddl; EXECUTE stmt; DEALLOCATE PREPARE stmt;
