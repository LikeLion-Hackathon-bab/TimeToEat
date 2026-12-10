package com.example.timetoeat.domain.article.service;

import com.example.timetoeat.domain.article.dto.ai.FoodCandidate;
import com.example.timetoeat.domain.article.dto.ai.InferenceResultDto;
import com.example.timetoeat.domain.article.entity.Article;
import com.example.timetoeat.domain.article.entity.MealSuggestion;
import com.example.timetoeat.domain.article.repository.ArticleRepository;
import com.example.timetoeat.domain.article.repository.ArticleTagRepository;
import com.example.timetoeat.domain.article.repository.MealLogRepository;
import com.example.timetoeat.domain.article.repository.MealSuggestionRepository;
import com.example.timetoeat.domain.article.repository.MealExtraRepository;
import com.example.timetoeat.domain.recommendation.service.MenuProfiles;
import tools.jackson.databind.ObjectMapper;
import com.example.timetoeat.domain.member.entity.MemberEntity;
import jakarta.persistence.EntityManager;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import java.time.*;
import java.util.List;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.*;

/** 인식 결과의 model_version 을 meal_suggestion 에 남긴다(버전별 채택률 집계용, 응답에는 없음). */
class MealSuggestionModelVersionTest {
    private static final ZoneId KST = ZoneId.of("Asia/Seoul");
    private static final ZonedDateTime NOW = ZonedDateTime.of(2026, 12, 10, 13, 0, 0, 0, KST);
    private static final long ARTICLE = 10L, AUTHOR = 1L;
    private static final String V1 = "siglip-base-patch16-256-multilingual@8952a4e+labels.1a2b3c4d+rules.2";

    private final ArticleRepository articles = mock(ArticleRepository.class);
    private final MealLogRepository logs = mock(MealLogRepository.class);
    private final ArticleTagRepository tags = mock(ArticleTagRepository.class);
    private final MealSuggestionRepository suggestions = mock(MealSuggestionRepository.class);
    private final EntityManager em = mock(EntityManager.class);
    private final MealSuggestionService service = new MealSuggestionService(articles, suggestions, logs,
            new ArticleAiCommandService(articles, logs, tags, em, Clock.fixed(NOW.toInstant(), KST)),
            new MenuCatalog(), mock(ArticleAccess.class), mock(MealExtraRepository.class),
            new MealExtraKinds(new MenuProfiles(new ObjectMapper())));
    private final List<FoodCandidate> cands = List.of(new FoodCandidate("04017001", "된장찌개", 0.45));
    private Article article;

    @BeforeEach
    void setUp() {
        article = mock(Article.class);
        when(article.getId()).thenReturn(ARTICLE);
        when(article.getAuthor()).thenReturn(MemberEntity.builder().id(AUTHOR).build());
        when(article.getMealDate()).thenReturn(NOW.toLocalDate());
        when(article.getMealTime()).thenReturn(LocalTime.of(12, 0));
        when(articles.findById(ARTICLE)).thenReturn(Optional.of(article));
        when(tags.findTaggedMemberIds(ARTICLE)).thenReturn(List.of());
        when(logs.findByArticle_IdAndMember_Id(anyLong(), anyLong())).thenReturn(Optional.empty());
        when(em.getReference(eq(MemberEntity.class), anyLong())).thenAnswer(i -> MemberEntity.builder().id(i.getArgument(1)).build());
    }

    private static InferenceResultDto inferred(String version, List<FoodCandidate> candidates) {
        return InferenceResultDto.builder().code(InferenceResultDto.UNKNOWN_CODE).label("식별불가").confidence(0)
                .timestamp(NOW.toOffsetDateTime()).candidates(candidates).modelVersion(version).build();
    }

    @Test
    void 첫_인식_행에_버전을_남긴다() {
        when(suggestions.lockByArticleId(ARTICLE)).thenReturn(Optional.empty());
        service.saveInference(ARTICLE, inferred(V1, cands));
        ArgumentCaptor<MealSuggestion> c = ArgumentCaptor.forClass(MealSuggestion.class);
        verify(suggestions).saveAndFlush(c.capture());
        assertEquals(V1, c.getValue().getModelVersion());
    }

    @Test
    void 다시_인식하면_새_버전으로_바꾸고_예전_서버는_null() {
        MealSuggestion s = MealSuggestion.pending(article, cands);
        s.recordModelVersion("old@1234567+labels.00000000+rules.1");
        when(suggestions.lockByArticleId(ARTICLE)).thenReturn(Optional.of(s));
        service.saveInference(ARTICLE, inferred(V1, cands));
        assertEquals(V1, s.getModelVersion());
        service.saveInference(ARTICLE, inferred(null, cands));
        assertNull(s.getModelVersion(), "model_version 이 없는 food-ai 결과");
    }

    @Test
    void 글쓴이가_고른_뒤_늦은_인식은_버전을_바꾸지_않고_사진을_바꾸면_지운다() {
        MealSuggestion s = MealSuggestion.pending(article, cands);
        s.recordModelVersion(V1);
        s.confirm("04017001");
        when(suggestions.lockByArticleId(ARTICLE)).thenReturn(Optional.of(s));
        service.saveInference(ARTICLE, inferred("other@7654321+labels.11111111+rules.3", cands));
        assertEquals(V1, s.getModelVersion(), "글쓴이가 본 후보를 만든 버전");

        s.resetForNewPhoto();
        assertNull(s.getModelVersion());
    }
}
