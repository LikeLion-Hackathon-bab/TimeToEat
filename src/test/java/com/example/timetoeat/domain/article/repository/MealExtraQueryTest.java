package com.example.timetoeat.domain.article.repository;

import com.example.timetoeat.domain.article.dto.EatenMenu;
import com.example.timetoeat.domain.article.entity.Article;
import com.example.timetoeat.domain.article.entity.MealExtra;
import com.example.timetoeat.domain.article.entity.MealExtraKind;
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
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * 같이 먹은 메뉴(meal_extra)를 읽기 쿼리 4곳에 더한다. 식사(MAIN)만, 그 글의 meal_log 가 있는 회원만, 같은 글 같은 코드는 한 번.
 * H2(MySQL 모드)에서 쿼리를 실제로 돌린다(HQL union·from 절 서브쿼리가 파싱·실행되는지도 본다).
 */
@DataJpaTest(properties = {
        "spring.datasource.url=jdbc:h2:mem:mealextra;MODE=MySQL;DATABASE_TO_LOWER=TRUE;DB_CLOSE_DELAY=-1",
        "spring.jpa.properties.hibernate.dialect=org.hibernate.dialect.H2Dialect",
        "spring.jpa.hibernate.ddl-auto=create-drop",
        "spring.jpa.show-sql=false",
        "spring.datasource.driver-class-name=org.h2.Driver",
        "spring.datasource.username=sa",
        "spring.datasource.password=",
})
@AutoConfigureTestDatabase(replace = AutoConfigureTestDatabase.Replace.NONE)
class MealExtraQueryTest {
    private static final Instant NOW = Instant.now().truncatedTo(ChronoUnit.SECONDS);
    private static final String JJAJANG = "02011027", TANGSUYUK = "10012008", DANMUJI = "11011002", RAMEN = "02012001";

    @Autowired MealLogRepository mealLogs;
    @Autowired MealExtraRepository extras;
    @Autowired ArticleRepository articles;
    @Autowired ArticleStatisticsRepository stats;
    @Autowired MemberJpaRepository members;

    private MemberEntity member(String name) {
        return members.saveAndFlush(MemberEntity.builder().username(name).email(name + "@qa.test").role(Role.ROLE_MEMBER).build());
    }

    private Article article(MemberEntity author) {
        return articles.save(Article.builder().author(author).imageUrl("https://cdn.example.com/qa.jpg")
                .mealDate(LocalDate.now()).mealTime(LocalTime.NOON).build());
    }

    private void ate(Article a, MemberEntity m, String code, double confidence, Instant at) {
        mealLogs.saveAndFlush(MealLog.builder().article(a).member(m).code(code).label("메뉴" + code)
                .confidence(confidence).tsUtc(at).build());
    }

    private void extra(Article a, String code, MealExtraKind kind) {
        extras.saveAndFlush(new MealExtra(a, code, "같이" + code, kind));
    }

    @Test
    void 추천_제외는_대표와_같이_먹은_식사_메뉴_반찬은_뺀다() {
        MemberEntity me = member("김하늘");
        Article a = article(me);
        ate(a, me, JJAJANG, 0.7, NOW.minus(2, ChronoUnit.HOURS));
        extra(a, TANGSUYUK, MealExtraKind.MAIN);
        extra(a, DANMUJI, MealExtraKind.SIDE);
        // 기록(meal_log)이 없는 남의 글의 같이 먹은 메뉴는 내 것이 아니다
        MemberEntity other = member("이서준");
        Article b = article(other);
        ate(b, other, RAMEN, 1.0, NOW.minus(1, ChronoUnit.HOURS));
        extra(b, "01011001", MealExtraKind.MAIN);

        assertThat(mealLogs.findCodesSince(me.getId(), NOW.minus(3, ChronoUnit.DAYS)))
                .containsExactlyInAnyOrder(JJAJANG, TANGSUYUK);
        assertThat(mealLogs.findCodesSince(me.getId(), NOW.minus(1, ChronoUnit.HOURS))).isEmpty(); // 기간은 그 기록의 시각
    }

    @Test
    void 태그된_사람도_그_글을_먹었으면_같이_먹은_메뉴가_들어간다() {
        MemberEntity author = member("박지민");
        MemberEntity tagged = member("최유진");
        Article a = article(author);
        Instant at = NOW.minus(3, ChronoUnit.HOURS);
        ate(a, author, JJAJANG, 1.0, at);
        ate(a, tagged, JJAJANG, 1.0, at);
        extra(a, TANGSUYUK, MealExtraKind.MAIN);
        extra(a, DANMUJI, MealExtraKind.SIDE);

        List<EatenMenu> got = mealLogs.findMainExtrasOf(List.of(author.getId(), tagged.getId()),
                NOW.minus(72, ChronoUnit.HOURS), NOW);
        assertThat(got).extracting(EatenMenu::memberId).containsExactlyInAnyOrder(author.getId(), tagged.getId());
        assertThat(got).allSatisfy(e -> {
            assertThat(e.code()).isEqualTo(TANGSUYUK);
            assertThat(e.tsUtc()).isEqualTo(at);
        });
    }

    @Test
    void 대표와_같은_코드는_최근_메뉴에_두_번_넣지_않는다() {
        MemberEntity me = member("정민호");
        Article a = article(me);
        ate(a, me, JJAJANG, 1.0, NOW.minus(1, ChronoUnit.HOURS));
        extra(a, JJAJANG, MealExtraKind.MAIN); // 서버는 막지만 남아 있어도 한 번만
        assertThat(mealLogs.findMainExtrasOf(List.of(me.getId()), NOW.minus(72, ChronoUnit.HOURS), NOW)).isEmpty();
    }

    @Test
    void N명이_먹은_메뉴는_같이_먹은_식사_메뉴도_세고_한_사람은_한_번() {
        MemberEntity me = member("한지우");
        MemberEntity a = member("윤서연");
        MemberEntity b = member("강도윤");
        Instant hourAgo = NOW.minus(1, ChronoUnit.HOURS);

        Article a1 = article(a);
        ate(a1, a, JJAJANG, 0.7, hourAgo);           // 대표는 추정만(세지 않음)
        extra(a1, TANGSUYUK, MealExtraKind.MAIN);   // 같이 먹은 메뉴는 글쓴이가 확인한 것이라 센다
        extra(a1, DANMUJI, MealExtraKind.SIDE);     // 반찬은 세지 않음
        Article a2 = article(a);
        ate(a2, a, TANGSUYUK, 1.0, hourAgo);         // 같은 사람이 대표로도 먹음 → 한 명
        Article b1 = article(b);
        ate(b1, b, RAMEN, 1.0, hourAgo);
        extra(b1, TANGSUYUK, MealExtraKind.MAIN);
        Article mine = article(me);
        ate(mine, me, JJAJANG, 1.0, hourAgo);
        extra(mine, TANGSUYUK, MealExtraKind.MAIN); // 나는 세지 않는다

        Map<String, Long> eaters = new HashMap<>();
        for (Object[] row : mealLogs.countEatersSince(me.getId(), NOW.minus(14, ChronoUnit.DAYS))) {
            eaters.put((String) row[0], ((Number) row[1]).longValue());
        }
        assertThat(eaters).containsOnly(Map.entry(TANGSUYUK, 2L), Map.entry(RAMEN, 1L));
    }

    @Test
    void 통계_많이_먹은_음식은_대표와_식사_메뉴를_글마다_한_번() {
        MemberEntity me = member("오세훈");
        Article a1 = article(me);
        ate(a1, me, JJAJANG, 1.0, NOW);
        extra(a1, TANGSUYUK, MealExtraKind.MAIN);
        extra(a1, DANMUJI, MealExtraKind.SIDE);
        Article a2 = article(me);
        ate(a2, me, TANGSUYUK, 1.0, NOW);
        extra(a2, JJAJANG, MealExtraKind.MAIN);
        Article a3 = article(me);
        ate(a3, me, JJAJANG, 1.0, NOW);
        extra(a3, JJAJANG, MealExtraKind.MAIN); // 같은 글 같은 코드 → 한 번

        Map<String, Long> foods = new HashMap<>();
        LocalDate today = LocalDate.now();
        for (Object[] row : stats.countFoods(me.getId(), today.minusDays(1), today.plusDays(1))) {
            foods.put((String) row[0], ((Number) row[2]).longValue());
        }
        assertThat(foods).containsOnly(Map.entry(JJAJANG, 3L), Map.entry(TANGSUYUK, 2L));
    }

    @Test
    void 코드별_삭제와_글_전체_삭제() {
        MemberEntity me = member("서지호");
        Article a = article(me);
        extra(a, TANGSUYUK, MealExtraKind.MAIN);
        extra(a, DANMUJI, MealExtraKind.SIDE);
        assertThat(extras.deleteByArticleIdAndCode(a.getId(), TANGSUYUK)).isEqualTo(1);
        assertThat(extras.findByArticle_IdOrderByIdAsc(a.getId())).extracting(MealExtra::getCode).containsExactly(DANMUJI);
        assertThat(extras.deleteByArticleId(a.getId())).isEqualTo(1);
        assertThat(extras.findByArticle_IdOrderByIdAsc(a.getId())).isEmpty();
    }
}
