-- 사진 인식 상위 후보(최대 3개)와 글쓴이의 선택. 글 하나에 한 행. 글을 지우면 같이 지워진다.
-- 서버를 새 버전으로 띄우기 전에 한 번 적용한다(ddl-auto=validate). 여러 번 실행해도 된다.
-- 형식은 Hibernate 6(MySQL 8)이 MealSuggestion 엔티티에서 만드는 DDL과 같다.
-- status 는 PENDING(고르기 전) | CONFIRMED(골랐음) | DISMISSED(다 아니에요). 값이 늘 때 ALTER 하지 않도록 VARCHAR.
-- 되돌리기: 이전 버전 서버는 이 표를 쓰지 않으니 그대로 둬도 된다. 지우려면 DROP TABLE meal_suggestion;
CREATE TABLE IF NOT EXISTS meal_suggestion (
    id BIGINT NOT NULL AUTO_INCREMENT,
    article_id BIGINT NOT NULL,
    candidates_json VARCHAR(1000) NOT NULL,        -- [{"code","label","confidence"}]
    status VARCHAR(16) NOT NULL,
    chosen_code VARCHAR(16) NULL,
    version BIGINT NOT NULL,                       -- 낙관적 잠금(@Version)
    created_at DATETIME(6) NOT NULL,
    updated_at DATETIME(6) NOT NULL,
    PRIMARY KEY (id),
    UNIQUE KEY uk_meal_suggestion_article (article_id),
    CONSTRAINT fk_meal_suggestion_article FOREIGN KEY (article_id) REFERENCES article (id) ON DELETE CASCADE
);
