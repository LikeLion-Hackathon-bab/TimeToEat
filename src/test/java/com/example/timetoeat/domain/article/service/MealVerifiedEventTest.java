package com.example.timetoeat.domain.article.service;

import com.example.timetoeat.domain.article.dto.request.AiInferenceUpsertRequest;
import com.example.timetoeat.domain.article.entity.Article;
import com.example.timetoeat.domain.article.entity.MealLog;
import com.example.timetoeat.domain.article.event.MealVerifiedEvent;
import com.example.timetoeat.domain.article.repository.ArticleRepository;
import com.example.timetoeat.domain.article.repository.ArticleTagRepository;
import com.example.timetoeat.domain.article.repository.MealLogRepository;
import com.example.timetoeat.domain.member.entity.MemberEntity;
import com.example.timetoeat.domain.referral.entity.ReferralCode;
import com.example.timetoeat.domain.referral.entity.ReferralRewardStatus;
import com.example.timetoeat.domain.referral.repository.ReferralCodeRepository;
import com.example.timetoeat.domain.referral.service.ReferralRewardListener;
import com.example.timetoeat.domain.referral.service.ReferralRewardService;
import jakarta.persistence.EntityManager;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.context.ApplicationEventPublisher;

import java.time.*;
import java.util.List;
import java.util.Optional;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.*;

/**
 * 챌린지·추천 보상은 식사로 확인된 글만 센다(E-04). 사진 인식은 글을 올린 뒤에 끝나므로,
 * 글쓴이 식사 기록이 처음 생길 때 알려 보상·달성 알림이 다시 세게 한다.
 */
class MealVerifiedEventTest {
    private static final ZoneId KST = ZoneId.of("Asia/Seoul");
    private final Clock clock = Clock.fixed(ZonedDateTime.of(2026, 12, 5, 13, 0, 0, 0, KST).toInstant(), KST);

    private final ArticleRepository articles = mock(ArticleRepository.class);
    private final MealLogRepository logs = mock(MealLogRepository.class);
    private final ArticleTagRepository tags = mock(ArticleTagRepository.class);
    private final EntityManager em = mock(EntityManager.class);
    private final ApplicationEventPublisher events = mock(ApplicationEventPublisher.class);
    private final ArticleAiCommandService service = new ArticleAiCommandService(articles, logs, tags, em, clock);

    private final MemberEntity author = MemberEntity.builder().id(1L).build();
    private final MemberEntity friend = MemberEntity.builder().id(2L).build();
    private Article article;

    @BeforeEach
    void setUp() {
        service.setEvents(events);
        article = mock(Article.class);
        when(article.getId()).thenReturn(10L);
        when(article.getAuthor()).thenReturn(author);
        when(article.getMealDate()).thenReturn(LocalDate.of(2026, 12, 5));
        when(article.getMealTime()).thenReturn(LocalTime.NOON);
        when(article.getCreatedAt()).thenReturn(LocalDateTime.of(2026, 12, 5, 12, 30));
        when(articles.findByIdForUpdate(10L)).thenReturn(Optional.of(article));
        when(tags.findTaggedMemberIds(10L)).thenReturn(List.of(2L));
        when(em.getReference(MemberEntity.class, 1L)).thenReturn(author);
        when(em.getReference(MemberEntity.class, 2L)).thenReturn(friend);
    }

    private AiInferenceUpsertRequest food() {
        return AiInferenceUpsertRequest.builder().code("02011027").label("자장면").confidence(0.9)
                .timestamp(OffsetDateTime.now(clock)).build();
    }

    @Test
    void 사진에서_음식을_처음_찾으면_글쓴이_한_번만_알린다() {
        when(logs.findByArticle_IdAndMember_Id(eq(10L), anyLong())).thenReturn(Optional.empty());
        service.upsertInferredMealLog(10L, food());
        verify(events, times(1)).publishEvent(new MealVerifiedEvent(10L, 1L));
        verify(events, times(1)).publishEvent(any(Object.class));
    }

    @Test
    void 메뉴를_처음_고르면_알린다() {
        when(logs.findByArticle_IdAndMember_Id(eq(10L), anyLong())).thenReturn(Optional.empty());
        service.confirmMealLog(article, "01014004", "김치찌개");
        verify(events).publishEvent(new MealVerifiedEvent(10L, 1L));
    }

    @Test
    void 이미_기록이_있으면_메뉴를_바꿔도_다시_알리지_않는다() {
        MealLog existing = mock(MealLog.class);
        when(existing.getTsUtc()).thenReturn(Instant.now(clock));
        when(logs.findByArticle_IdAndMember_Id(eq(10L), anyLong())).thenReturn(Optional.of(existing));
        service.confirmMealLog(article, "01014004", "김치찌개");
        verify(events, never()).publishEvent(any(Object.class));
    }

    @Test
    void 식사_확인되면_추천_보상을_다시_본다() {
        ReferralCodeRepository referrals = mock(ReferralCodeRepository.class);
        ReferralRewardService rewards = mock(ReferralRewardService.class);
        ReferralCode ref = mock(ReferralCode.class);
        when(ref.getId()).thenReturn(7L);
        when(ref.getRewardStatus()).thenReturn(ReferralRewardStatus.PENDING);
        when(referrals.findByUsedBy_Id(1L)).thenReturn(Optional.of(ref));

        new ReferralRewardListener(referrals, rewards).on(new MealVerifiedEvent(10L, 1L));
        verify(rewards).process(7L);
    }
}
