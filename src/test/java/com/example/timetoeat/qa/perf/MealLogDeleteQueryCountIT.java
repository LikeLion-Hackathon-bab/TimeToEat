package com.example.timetoeat.qa.perf;

import com.example.timetoeat.domain.article.repository.MealLogRepository;
import com.example.timetoeat.qa.QaIntegrationSupport;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.annotation.Import;
import org.springframework.transaction.support.TransactionTemplate;

import java.time.LocalDate;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * 글의 식사 기록을 모두 지울 때 행 수만큼 DELETE 를 보내지 않는지 본다(#648).
 * 예전에는 이름으로 만든 삭제라 1행이면 SQL 2개, 6행이면 7개였다.
 */
@Import(StatementCounter.Config.class)
class MealLogDeleteQueryCountIT extends QaIntegrationSupport {
    @Autowired MealLogRepository mealLogs;
    @Autowired TransactionTemplate tx;

    private long articleWithLogs(int rows) {
        var author = member("글쓴이" + rows);
        jdbc.update("insert into article(author_id,image_url,meal_date,meal_time,like_count,comment_count,created_at,updated_at,version) values (?,?,?,?,0,0,now(),now(),0)",
                author.getId(), "https://cdn.example.invalid/" + UUID.randomUUID() + ".png", LocalDate.now(), "12:00:00");
        long article = jdbc.queryForObject("select max(id) from article where author_id = ?", Long.class, author.getId());
        mealLogged(article, author.getId());
        for (int i = 1; i < rows; i++) mealLogged(article, member("태그" + rows + "_" + i).getId());
        return article;
    }

    record Result(int sql, int deleted) {}

    private Result delete(long article) {
        StatementCounter.reset();
        int deleted = tx.execute(s -> mealLogs.deleteByArticle_Id(article));
        int sql = StatementCounter.count();
        assertThat(jdbc.queryForObject("select count(*) from meal_log where article_id = ?", Integer.class, article)).isZero();
        return new Result(sql, deleted);
    }

    @Test
    void 식사_기록이_늘어도_지우는_SQL_은_같다() {
        long a1 = articleWithLogs(1), a6 = articleWithLogs(6), other = articleWithLogs(2);
        Result one = delete(a1), six = delete(a6);
        System.out.println("MEAL-LOG-DELETE-SQL 1=" + one.sql() + " 6=" + six.sql());
        assertThat(six.sql()).isEqualTo(one.sql());
        assertThat(one.deleted()).isEqualTo(1);
        assertThat(six.deleted()).isEqualTo(6);
        // 다른 글의 기록은 그대로
        assertThat(jdbc.queryForObject("select count(*) from meal_log where article_id = ?", Integer.class, other)).isEqualTo(2);
    }
}
