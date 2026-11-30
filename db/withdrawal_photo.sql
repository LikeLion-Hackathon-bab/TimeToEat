-- 탈퇴 회원 사진 원본 삭제 기록(#457). 개인정보 처리방침: 사진 원본은 탈퇴 뒤 30일 안에 지운다.
-- photos_deleted_at: Socket 이 S3 에서 지운 시각. 비어 있으면 주기 작업이 다시 시도한다.
-- NULL·기본값 있는 열만 더하므로 병합 전 선적용 가능. 여러 번 돌려도 같다.
SET @has_col := (SELECT COUNT(*) FROM information_schema.COLUMNS
                 WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'member_withdrawal' AND COLUMN_NAME = 'photos_deleted_at');
SET @ddl := IF(@has_col = 0,
  'ALTER TABLE member_withdrawal ADD COLUMN photos_deleted_at DATETIME(6) NULL, ADD COLUMN photos_attempts INT NOT NULL DEFAULT 0',
  'DO 0');
PREPARE stmt FROM @ddl; EXECUTE stmt; DEALLOCATE PREPARE stmt;
-- 확인: SELECT COUNT(*) FROM member_withdrawal WHERE photos_deleted_at IS NULL;  → 사진 삭제 대기 수
-- 되돌리기: 앱만 이전 버전으로. 열은 남겨 둬도 된다.
