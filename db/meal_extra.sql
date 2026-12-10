-- 글쓴이가 확인한 "같이 먹은 메뉴"(대표 메뉴 말고). 글 하나에 여러 행, 같은 코드는 한 번. 글을 지우면 같이 지워진다.
-- 그 글의 meal_log 가 있는 회원(글쓴이·태그를 수락한 사람)이 같이 먹은 것으로 본다. 회원별 행은 두지 않는다.
-- kind 는 MAIN(한 끼 식사) | SIDE(반찬·김치·국). 서버가 메뉴 표(menu-profile m)로 정한다. 값이 늘 때 ALTER 하지 않도록 VARCHAR.
-- 서버를 새 버전으로 띄우기 전에 한 번 적용한다(ddl-auto=validate). 여러 번 실행해도 된다. 표 추가라 병합 전에 먼저 적용해도 된다.
-- 형식은 Hibernate 6(MySQL 8)이 MealExtra 엔티티에서 만드는 DDL과 같다.
-- 되돌리기: 이전 버전 서버는 이 표를 쓰지 않으니 그대로 둬도 된다. 지우려면 DROP TABLE meal_extra;
CREATE TABLE IF NOT EXISTS meal_extra (
    id BIGINT NOT NULL AUTO_INCREMENT,
    article_id BIGINT NOT NULL,
    code VARCHAR(16) NOT NULL,
    label VARCHAR(100) NOT NULL,
    kind VARCHAR(8) NOT NULL,
    created_at DATETIME(6) NOT NULL,
    updated_at DATETIME(6) NOT NULL,
    PRIMARY KEY (id),
    UNIQUE KEY uk_meal_extra_article_code (article_id, code),
    KEY idx_meal_extra_code (code),
    CONSTRAINT fk_meal_extra_article FOREIGN KEY (article_id) REFERENCES article (id) ON DELETE CASCADE
);
