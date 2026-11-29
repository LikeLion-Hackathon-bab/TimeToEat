package com.example.timetoeat.domain.article.service;

import com.example.timetoeat.domain.article.dto.ai.FoodCandidate;
import com.example.timetoeat.domain.article.dto.ai.InferenceResultDto;
import com.example.timetoeat.domain.article.entity.Article;
import com.example.timetoeat.domain.article.entity.MealLog;
import com.example.timetoeat.domain.article.entity.MealSuggestion;
import com.example.timetoeat.domain.article.entity.MealSuggestionStatus;
import com.example.timetoeat.domain.article.exception.ArticleErrorCode;
import com.example.timetoeat.domain.article.repository.ArticleRepository;
import com.example.timetoeat.domain.article.repository.ArticleTagRepository;
import com.example.timetoeat.domain.article.repository.MealLogRepository;
import com.example.timetoeat.domain.article.repository.MealSuggestionRepository;
import com.example.timetoeat.domain.member.entity.MemberEntity;
import com.example.timetoeat.global.error.exception.CustomException;
import jakarta.persistence.EntityManager;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import java.time.*;
import java.util.List;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.*;

/** 사진 인식 후보 고르기 규칙(글쓴이만, 204, 고르기·다 아니에요, 다시 추론해도 선택 유지). */
class MealSuggestionServiceTest {
    private static final ZoneId KST = ZoneId.of("Asia/Seoul");
    private static final ZonedDateTime NOW = ZonedDateTime.of(2026, 11, 29, 13, 0, 0, 0, KST);
    private static final long ARTICLE = 10L, AUTHOR = 1L, TAGGED = 2L, OTHER = 3L;

    private final ArticleRepository articles = mock(ArticleRepository.class);
    private final MealLogRepository logs = mock(MealLogRepository.class);
    private final ArticleTagRepository tags = mock(ArticleTagRepository.class);
    private final MealSuggestionRepository suggestions = mock(MealSuggestionRepository.class);
    private final EntityManager em = mock(EntityManager.class);
    private final ArticleAiCommandService mealLogService =
            new ArticleAiCommandService(articles, logs, tags, em, Clock.fixed(NOW.toInstant(), KST));
    private final MealSuggestionService service = new MealSuggestionService(articles, suggestions, logs, mealLogService);

    private final List<FoodCandidate> cands = List.of(
            new FoodCandidate("04017001", "된장찌개", 0.45),
            new FoodCandidate("01014004", "김밥", 0.3),
            new FoodCandidate("01011001", "쌀밥", 0.2));
    private Article article;
    private MemberEntity author;

    @BeforeEach
    void setUp() {
        author = MemberEntity.builder().id(AUTHOR).build();
        article = mock(Article.class);
        when(article.getId()).thenReturn(ARTICLE);
        when(article.getAuthor()).thenReturn(author);
        when(article.isAuthoredBy(AUTHOR)).thenReturn(true);
        when(article.getMealDate()).thenReturn(NOW.toLocalDate());
        when(article.getMealTime()).thenReturn(LocalTime.of(12, 0));
        when(articles.findById(ARTICLE)).thenReturn(Optional.of(article));
        when(articles.findByIdForUpdate(ARTICLE)).thenReturn(Optional.of(article));
        when(tags.findTaggedMemberIds(ARTICLE)).thenReturn(List.of(TAGGED));
        when(logs.findByArticle_IdAndMember_Id(anyLong(), anyLong())).thenReturn(Optional.empty());
        when(em.getReference(eq(MemberEntity.class), anyLong())).thenAnswer(i -> MemberEntity.builder().id(i.getArgument(1)).build());
    }

    private MealSuggestion pending() {
        MealSuggestion s = MealSuggestion.pending(article, cands);
        when(suggestions.findByArticle_Id(ARTICLE)).thenReturn(Optional.of(s));
        when(suggestions.lockByArticleId(ARTICLE)).thenReturn(Optional.of(s));
        return s;
    }

    private static ArticleErrorCode errorOf(Runnable r) {
        return (ArticleErrorCode) assertThrows(CustomException.class, r::run).getBaseError();
    }

    @Test
    void 글쓴이가_아니면_403() {
        pending();
        assertEquals(ArticleErrorCode.NO_PERMISSION, errorOf(() -> service.get(ARTICLE, OTHER)));
        assertEquals(ArticleErrorCode.NO_PERMISSION, errorOf(() -> service.choose(ARTICLE, OTHER, "01014004")));
        verify(logs, never()).save(any());
    }

    @Test
    void 글이_없으면_404() {
        when(articles.findById(99L)).thenReturn(Optional.empty());
        assertEquals(ArticleErrorCode.ARTICLE_NOT_FOUND, errorOf(() -> service.get(99L, AUTHOR)));
    }

    @Test
    void 후보가_없으면_빈_값() {
        noSuggestion();
        assertTrue(service.get(ARTICLE, AUTHOR).isEmpty());
        assertEquals(ArticleErrorCode.MEAL_SUGGESTION_NOT_FOUND, errorOf(() -> service.choose(ARTICLE, AUTHOR, null)));
    }

    @Test
    void 조회는_글쓴이의_지금_기록을_current로() {
        pending();
        MealLog mine = MealLog.builder().article(article).member(author).code("04017001").label("된장찌개")
                .confidence(0.7).tsUtc(NOW.toInstant()).build();
        when(logs.findByArticle_IdAndMember_Id(ARTICLE, AUTHOR)).thenReturn(Optional.of(mine));

        var res = service.get(ARTICLE, AUTHOR).orElseThrow();
        assertEquals(MealSuggestionStatus.PENDING, res.status());
        assertEquals("04017001", res.current().code());
        assertEquals("된장찌개", res.current().label());
        assertEquals(cands, res.candidates());
    }

    @Test
    void 후보를_고르면_글쓴이와_태그된_사용자_기록을_신뢰도_1로() {
        MealSuggestion s = pending();
        // 글쓴이는 추론으로 남은 기록이 있다(시각 유지), 태그된 사용자는 없다(글의 식사 시각으로)
        Instant kept = NOW.minusHours(3).toInstant();
        MealLog mine = MealLog.builder().article(article).member(author).code("04017001").label("된장찌개")
                .confidence(0.45).tsUtc(kept).build();
        when(logs.findByArticle_IdAndMember_Id(ARTICLE, AUTHOR)).thenReturn(Optional.of(mine));

        var res = service.choose(ARTICLE, AUTHOR, "01014004");

        assertEquals("01014004", mine.getCode());
        assertEquals("김밥", mine.getLabel());
        assertEquals(1.0, mine.getConfidence());
        assertEquals(kept, mine.getTsUtc());

        ArgumentCaptor<MealLog> c = ArgumentCaptor.forClass(MealLog.class);
        verify(logs).save(c.capture());
        MealLog tagged = c.getValue();
        assertEquals(TAGGED, tagged.getMember().getId());
        assertEquals("01014004", tagged.getCode());
        assertEquals(1.0, tagged.getConfidence());
        assertEquals(NOW.withHour(12).toInstant(), tagged.getTsUtc());

        assertEquals(MealSuggestionStatus.CONFIRMED, s.getStatus());
        assertEquals("01014004", s.getChosenCode());
        assertEquals(MealSuggestionStatus.CONFIRMED, res.status());
        assertEquals("김밥", res.current().label());
        assertEquals(3, res.candidates().size());
    }

    @Test
    void 다_아니에요는_기록을_지우고_DISMISSED() {
        MealSuggestion s = pending();
        s.confirm("01014004"); // 고른 뒤 마음이 바뀜

        var res = service.choose(ARTICLE, AUTHOR, null);

        verify(logs).deleteByArticle_Id(ARTICLE);
        assertEquals(MealSuggestionStatus.DISMISSED, s.getStatus());
        assertNull(s.getChosenCode());
        assertEquals(MealSuggestionStatus.DISMISSED, res.status());
        assertNull(res.current());
    }

    @Test
    void 후보에_없는_코드는_400() {
        MealSuggestion s = pending();
        assertEquals(ArticleErrorCode.INVALID_MEAL_CANDIDATE, errorOf(() -> service.choose(ARTICLE, AUTHOR, "99999999")));
        assertEquals(ArticleErrorCode.INVALID_MEAL_CANDIDATE, errorOf(() -> service.choose(ARTICLE, AUTHOR, "00000000")));
        assertEquals(MealSuggestionStatus.PENDING, s.getStatus());
        verify(logs, never()).save(any());
        verify(logs, never()).deleteByArticle_Id(anyLong());
    }

    private static InferenceResultDto inferred(String code, List<FoodCandidate> candidates) {
        return InferenceResultDto.of(code, code, 0.9, NOW.minusHours(1).toOffsetDateTime(), candidates);
    }

    private void noSuggestion() {
        when(suggestions.lockByArticleId(ARTICLE)).thenReturn(Optional.empty());
        when(suggestions.findByArticle_Id(ARTICLE)).thenReturn(Optional.empty());
    }

    @Test
    void 추론_뒤_후보를_PENDING으로_저장하고_다시_추론하면_덮어씀() {
        noSuggestion();
        assertTrue(service.saveInference(ARTICLE, inferred(InferenceResultDto.UNKNOWN_CODE, cands)));
        ArgumentCaptor<MealSuggestion> c = ArgumentCaptor.forClass(MealSuggestion.class);
        verify(suggestions).saveAndFlush(c.capture());
        assertEquals(MealSuggestionStatus.PENDING, c.getValue().getStatus());
        verify(logs, never()).save(any()); // decided 가 없으면 식사 기록은 남기지 않는다

        MealSuggestion s = pending();
        var again = List.of(new FoodCandidate("02011027", "자장면", 0.5));
        assertTrue(service.saveInference(ARTICLE, inferred(InferenceResultDto.UNKNOWN_CODE, again)));
        assertEquals(again, s.getCandidates());
    }

    @Test
    void decided가_있으면_같은_트랜잭션에서_식사_기록도() {
        noSuggestion();
        assertTrue(service.saveInference(ARTICLE, inferred("04017001", cands)));
        verify(suggestions).lockByArticleId(ARTICLE);
        verify(logs, times(2)).save(any()); // 글쓴이 + 태그된 사용자
    }

    @Test
    void 후보도_decided도_없으면_저장하지_않음() {
        noSuggestion();
        assertFalse(service.saveInference(ARTICLE, inferred(InferenceResultDto.UNKNOWN_CODE, List.of())));
        verify(suggestions, never()).saveAndFlush(any());
        verify(logs, never()).save(any());
    }

    @Test
    void 다시_추론해도_CONFIRMED_DISMISSED는_그대로() {
        MealSuggestion confirmed = pending();
        confirmed.confirm("01014004");
        assertFalse(service.saveInference(ARTICLE, inferred("02011027", List.of(new FoodCandidate("02011027", "자장면", 0.9)))));
        assertEquals(cands, confirmed.getCandidates());
        assertEquals(MealSuggestionStatus.CONFIRMED, confirmed.getStatus());
        assertEquals("01014004", confirmed.getChosenCode());

        MealSuggestion dismissed = pending();
        dismissed.dismiss();
        assertFalse(service.saveInference(ARTICLE, inferred("02011027", List.of())));
        assertEquals(MealSuggestionStatus.DISMISSED, dismissed.getStatus());
        verify(suggestions, never()).saveAndFlush(any());
        verify(logs, never()).save(any());
    }

    @Test
    void 고르기는_먼저_행을_잠근다() {
        pending();
        service.choose(ARTICLE, AUTHOR, "01014004");
        var order = inOrder(suggestions, articles, logs);
        order.verify(suggestions).lockByArticleId(ARTICLE);
        order.verify(articles).findByIdForUpdate(ARTICLE); // 후보 → 글 순서(태그 수락과 차례로, #350)
        verify(suggestions, never()).findByArticle_Id(anyLong());
    }

    @Test
    void 신뢰도가_아주_낮은_후보는_버리고_남는_게_없으면_행을_만들지_않음() {
        noSuggestion();
        var junk = List.of(new FoodCandidate("04017001", "된장찌개", 0.01),
                new FoodCandidate("01014004", "김밥", 0.0), new FoodCandidate("01011001", "쌀밥", 0.019));
        assertFalse(service.saveInference(ARTICLE, inferred(InferenceResultDto.UNKNOWN_CODE, junk)));
        verify(suggestions, never()).saveAndFlush(any());

        var mixed = List.of(new FoodCandidate("04017001", "된장찌개", 0.3), new FoodCandidate("01014004", "김밥", 0.01));
        assertTrue(service.saveInference(ARTICLE, inferred(InferenceResultDto.UNKNOWN_CODE, mixed)));
        ArgumentCaptor<MealSuggestion> c = ArgumentCaptor.forClass(MealSuggestion.class);
        verify(suggestions).saveAndFlush(c.capture());
        assertEquals(List.of("04017001"), c.getValue().getCandidates().stream().map(FoodCandidate::code).toList());
    }

    @Test
    void 저장된_후보_JSON의_모르는_필드는_무시() {
        var conv = new com.example.timetoeat.domain.article.entity.MealSuggestionCandidatesConverter();
        var read = conv.convertToEntityAttribute("[{\"code\":\"01011001\",\"label\":\"쌀밥\",\"confidence\":0.4,\"image\":\"x.jpg\"}]");
        assertEquals(List.of(new FoodCandidate("01011001", "쌀밥", 0.4)), read);
        assertEquals(read, conv.convertToEntityAttribute(conv.convertToDatabaseColumn(read)));
    }
}
