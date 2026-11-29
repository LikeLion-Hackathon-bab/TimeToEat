package com.example.timetoeat.domain.article.service;

import com.example.timetoeat.domain.article.dto.request.AiInferenceUpsertRequest;
import com.example.timetoeat.domain.article.entity.Article;
import com.example.timetoeat.domain.article.entity.MealLog;
import com.example.timetoeat.domain.article.repository.ArticleRepository;
import com.example.timetoeat.domain.article.repository.ArticleTagRepository;
import com.example.timetoeat.domain.article.repository.MealLogRepository;
import com.example.timetoeat.domain.member.entity.MemberEntity;
import jakarta.persistence.EntityManager;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import java.time.*;
import java.util.List;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.*;

/**
 * 사진을 한국 시간 08:20에 올리고 식사 시간을 아침(09:00)으로 두면 식사 기록 시각이 미래가 된다.
 * 미래 시각은 최근 72시간(지금까지) 조회에서 빠지므로 올린 시각으로 저장해야 한다(#234).
 */
class MealLogTimeTest {
    private static final ZoneId KST = ZoneId.of("Asia/Seoul");
    private static final ZonedDateTime NOW = ZonedDateTime.of(2026, 11, 29, 8, 20, 0, 0, KST);
    private final Clock clock = Clock.fixed(NOW.toInstant(), KST);

    private final ArticleRepository articles = mock(ArticleRepository.class);
    private final MealLogRepository logs = mock(MealLogRepository.class);
    private final ArticleTagRepository tags = mock(ArticleTagRepository.class);
    private final EntityManager em = mock(EntityManager.class);
    private final ArticleAiCommandService service = new ArticleAiCommandService(articles, logs, tags, em, clock);

    private Instant saved(OffsetDateTime mealAt) {
        MemberEntity author = MemberEntity.builder().id(1L).build();
        Article article = mock(Article.class);
        when(article.getId()).thenReturn(10L);
        when(article.getAuthor()).thenReturn(author);
        when(articles.findByIdForUpdate(10L)).thenReturn(Optional.of(article));
        when(tags.findTaggedMemberIds(10L)).thenReturn(List.of());
        when(logs.findByArticle_IdAndMember_Id(eq(10L), anyLong())).thenReturn(Optional.empty());
        when(em.getReference(MemberEntity.class, 1L)).thenReturn(author);

        service.upsertMealLog(10L, AiInferenceUpsertRequest.builder()
                .code("02011027").label("자장면").confidence(0.9).timestamp(mealAt).build());

        ArgumentCaptor<MealLog> c = ArgumentCaptor.forClass(MealLog.class);
        verify(logs).save(c.capture());
        return c.getValue().getTsUtc();
    }

    @Test
    void 아직_오지_않은_식사_시간은_올린_시각으로_저장() {
        OffsetDateTime breakfast = NOW.withHour(9).withMinute(0).toOffsetDateTime();
        assertEquals(NOW.toInstant(), saved(breakfast));
    }

    @Test
    void 지난_식사_시간은_그대로_저장() {
        OffsetDateTime lateSnack = NOW.minusDays(1).withHour(20).withMinute(0).toOffsetDateTime();
        assertEquals(lateSnack.toInstant(), saved(lateSnack));
    }
}
