-- 내 홈 피드에서 글 숨기기(TimeToEat#348). 새 표라 여러 번 실행해도 같다.
-- 되돌리기: 보통은 앱만 이전 버전으로(이전 앱은 이 표를 보지 않아 숨긴 글이 다시 보인다).
CREATE TABLE IF NOT EXISTS article_feed_hide (
    id BIGINT NOT NULL AUTO_INCREMENT,
    member_id BIGINT NOT NULL,
    article_id BIGINT NOT NULL,
    created_at DATETIME(6) NOT NULL,
    PRIMARY KEY (id),
    UNIQUE KEY uk_article_feed_hide_member_article (member_id, article_id),
    KEY idx_article_feed_hide_article (article_id),
    CONSTRAINT fk_article_feed_hide_member FOREIGN KEY (member_id) REFERENCES member (id) ON DELETE CASCADE,
    CONSTRAINT fk_article_feed_hide_article FOREIGN KEY (article_id) REFERENCES article (id) ON DELETE CASCADE
);
