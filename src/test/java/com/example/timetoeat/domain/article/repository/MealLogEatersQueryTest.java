package com.example.timetoeat.domain.article.repository;

import com.example.timetoeat.domain.article.entity.Article;
import com.example.timetoeat.domain.article.entity.MealLog;
import com.example.timetoeat.domain.member.entity.MemberEntity;
import com.example.timetoeat.domain.member.repository.MemberJpaRepository;
import com.example.timetoeat.global.auth.model.Role;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.data.jpa.test.autoconfigure.DataJpaTest;
import org.springframework.boot.jdbc.test.autoconfigure.AutoConfigureTestDatabase;

import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalTime;
import java.time.temporal.ChronoUnit;
import java.util.HashMap;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * #522: "최근 2주 N명이 먹은 메뉴"는 확인한 기록(신뢰도 1.0)만 센다. 최근 3일 제외(findCodesSince)는 추정 기록도 쓴다.
 * H2(MySQL 모드)에서 쿼리를 실제로 돌린다.
 */
@DataJpaTest(properties = {
        "spring.datasource.url=jdbc:h2:mem:mealeaters;MODE=MySQL;DATABASE_TO_LOWER=TRUE;DB_CLOSE_DELAY=-1",
        "spring.jpa.properties.hibernate.dialect=org.hibernate.dialect.H2Dialect",
        "spring.jpa.hibernate.ddl-auto=create-drop",
        "spring.jpa.show-sql=false",
        "spring.datasource.driver-class-name=org.h2.Driver",
        "spring.datasource.username=sa",
        "spring.datasource.password=",
})
@AutoConfigureTestDatabase(replace = AutoConfigureTestDatabase.Replace.NONE)
class MealLogEatersQueryTest {
    private static final Instant NOW = Instant.now().truncatedTo(ChronoUnit.SECONDS);

    @Autowired MealLogRepository mealLogs;
    @Autowired ArticleRepository articles;
    @Autowired MemberJpaRepository members;

    private MemberEntity member(String name) {
        return members.saveAndFlush(MemberEntity.builder().username(name).email(name + "@qa.test").role(Role.ROLE_MEMBER).build());
    }

    private void ate(MemberEntity m, String code, double confidence, Instant at) {
        Article a = articles.save(Article.builder().author(m).imageUrl("https://cdn.example.com/qa.jpg")
                .mealDate(LocalDate.now()).mealTime(LocalTime.NOON).build());
        mealLogs.saveAndFlush(MealLog.builder().article(a).member(m).code(code).label("메뉴" + code)
                .confidence(confidence).tsUtc(at).build());
    }

    @Test
    void countsOnlyConfirmedLogsOfOthers() {
        MemberEntity me = member("김하늘");
        MemberEntity a = member("이서준");
        MemberEntity b = member("박지민");
        MemberEntity c = member("최유진");
        Instant hourAgo = NOW.minus(1, ChronoUnit.HOURS);

        ate(a, "06012005", MealLog.CONFIRMED_CONFIDENCE, hourAgo);
        ate(b, "06012005", MealLog.CONFIRMED_CONFIDENCE, hourAgo);
        ate(c, "06012005", 0.71, hourAgo);                  // 사진 인식 추정만 있다
        ate(a, "02011029", 0.99, hourAgo);                  // 추정만
        ate(me, "06012005", MealLog.CONFIRMED_CONFIDENCE, hourAgo); // 나는 세지 않는다
        ate(b, "04013008", MealLog.CONFIRMED_CONFIDENCE, NOW.minus(20, ChronoUnit.DAYS)); // 기간 밖

        Map<String, Long> eaters = new HashMap<>();
        for (Object[] row : mealLogs.countEatersSince(me.getId(), NOW.minus(14, ChronoUnit.DAYS))) {
            eaters.put((String) row[0], ((Number) row[1]).longValue());
        }
        assertThat(eaters).containsExactly(Map.entry("06012005", 2L));
    }

    @Test
    void recentCodesStillIncludeGuessedLogs() {
        MemberEntity me = member("정민호");
        ate(me, "02011029", 0.62, NOW.minus(2, ChronoUnit.HOURS));
        ate(me, "06012005", MealLog.CONFIRMED_CONFIDENCE, NOW.minus(1, ChronoUnit.HOURS));

        assertThat(mealLogs.findCodesSince(me.getId(), NOW.minus(3, ChronoUnit.DAYS)))
                .containsExactlyInAnyOrder("02011029", "06012005");
    }
}
