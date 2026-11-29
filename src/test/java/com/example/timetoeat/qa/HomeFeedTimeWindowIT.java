package com.example.timetoeat.qa;

import com.example.timetoeat.domain.article.dto.response.ArticleSummaryResponse;
import com.example.timetoeat.domain.article.entity.Article;
import com.example.timetoeat.domain.article.repository.ArticleRepository;
import com.example.timetoeat.domain.article.service.ArticleQueryService;
import com.example.timetoeat.domain.member.entity.MemberEntity;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.data.domain.PageRequest;

import java.sql.Timestamp;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.util.List;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 홈 피드 시간 범위(실제 MySQL, 마이크로초까지):
 * 정확히 24시간 전 글과 지금 시각의 글은 나오고, 24시간보다 1µs 오래된 글과 지금보다 1µs 뒤 글은 빠진다.
 * 프로필 글 목록에는 모두 남는다.
 */
class HomeFeedTimeWindowIT extends QaIntegrationSupport {
    @Autowired ArticleQueryService feed;
    @Autowired ArticleRepository articles;

    private long post(MemberEntity author, LocalDateTime createdAt) {
        var a = articles.save(Article.builder().author(author).imageUrl("https://cdn.example.invalid/" + UUID.randomUUID() + ".png")
                .mealDate(LocalDate.now()).mealTime(LocalTime.NOON).build());
        jdbc.update("update article set created_at=? where id=?", Timestamp.valueOf(createdAt), a.getId());
        return a.getId();
    }

    @Test
    void homeFeedKeepsOnlyLast24HoursUpToNow() {
        var me = member("경계");
        var now = LocalDateTime.of(2026, 11, 20, 12, 0, 0, 123_456_000);
        long exact = post(me, now.minusHours(24));
        long older = post(me, now.minusHours(24).minusNanos(1_000));
        long recent = post(me, now.minusHours(1));
        long atNow = post(me, now);
        long future = post(me, now.plusNanos(1_000));
        long farFuture = post(me, now.plusHours(2));

        List<Long> home = feed.getHomeFeed(me.getId(), PageRequest.of(0, 10), now)
                .map(ArticleSummaryResponse::getArticleId).getContent();
        assertEquals(List.of(atNow, recent, exact), home, "24시간 전 이상, 지금 이하인 글만 최신순으로");

        List<Long> profile = feed.getUserFeed(me.getId(), me.getId(), PageRequest.of(0, 10))
                .map(ArticleSummaryResponse::getArticleId).getContent();
        assertTrue(profile.containsAll(List.of(exact, older, recent, atNow, future, farFuture)), "프로필에는 모두 남는다");
    }
}
