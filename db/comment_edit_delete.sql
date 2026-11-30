-- 댓글 고치기와 답글이 있는 댓글 지우기(TimeToEat#346). 여러 번 실행해도 같다(열이 이미 있으면 건너뜀).
-- 되돌리기: 보통은 앱만 이전 버전으로. 새 열은 둬도 이전 앱이 무시한다.
-- 단, 이전 앱은 deleted_at 이 있는 행(지운 댓글 자리)을 빈 내용의 댓글로 보여 준다.

-- 마지막으로 고친 시각. NULL = 고친 적 없음.
SET @has := (SELECT COUNT(*) FROM information_schema.columns
             WHERE table_schema = DATABASE() AND table_name = 'article_comment' AND column_name = 'edited_at');
SET @sql := IF(@has = 0, 'ALTER TABLE article_comment ADD COLUMN edited_at DATETIME(6) NULL', 'SELECT 1');
PREPARE s FROM @sql; EXECUTE s; DEALLOCATE PREPARE s;

-- 답글이 있어 자리만 남긴 댓글을 지운 시각. NULL = 살아 있음.
SET @has := (SELECT COUNT(*) FROM information_schema.columns
             WHERE table_schema = DATABASE() AND table_name = 'article_comment' AND column_name = 'deleted_at');
SET @sql := IF(@has = 0, 'ALTER TABLE article_comment ADD COLUMN deleted_at DATETIME(6) NULL', 'SELECT 1');
PREPARE s FROM @sql; EXECUTE s; DEALLOCATE PREPARE s;
