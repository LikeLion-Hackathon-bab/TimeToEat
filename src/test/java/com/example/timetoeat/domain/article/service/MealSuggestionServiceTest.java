package com.example.timetoeat.domain.article.service;

import com.example.timetoeat.domain.article.dto.ai.FoodCandidate;
import com.example.timetoeat.domain.article.dto.ai.InferenceResultDto;
import com.example.timetoeat.domain.article.entity.Article;
import com.example.timetoeat.domain.article.entity.MealAnalysisStatus;
import com.example.timetoeat.domain.article.entity.MealLog;
import com.example.timetoeat.domain.article.entity.MealSuggestion;
import com.example.timetoeat.domain.article.entity.MealSuggestionStatus;
import com.example.timetoeat.domain.article.exception.ArticleErrorCode;
import com.example.timetoeat.domain.article.repository.ArticleRepository;
import com.example.timetoeat.domain.article.repository.ArticleTagRepository;
import com.example.timetoeat.domain.article.repository.MealExtraRepository;
import com.example.timetoeat.domain.article.repository.MealLogRepository;
import com.example.timetoeat.domain.recommendation.service.MenuProfiles;
import tools.jackson.databind.ObjectMapper;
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
    private final ArticleAccess access = mock(ArticleAccess.class);
    private final MealExtraRepository extras = mock(MealExtraRepository.class);
    private final MealSuggestionService service = new MealSuggestionService(articles, suggestions, logs, mealLogService,
            new MenuCatalog(), access, extras, new MealExtraKinds(new MenuProfiles(new ObjectMapper())));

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
        // 글쓴이가 아니고 글은 보이는 회원(친구)이면 403. 판정 자체는 ArticleAccessTest 에서 본다.
        doThrow(new CustomException(ArticleErrorCode.NO_PERMISSION)).when(access).requireAuthor(eq(OTHER), any());
        doThrow(new CustomException(ArticleErrorCode.NO_PERMISSION)).when(access).requireAuthorCanChange(eq(OTHER), any());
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
        assertEquals(ArticleErrorCode.NO_PERMISSION, errorOf(() -> service.choose(ARTICLE, OTHER, "01014004", null)));
        verify(logs, never()).save(any());
    }

    @Test
    void 글이_없으면_404() {
        when(articles.findById(99L)).thenReturn(Optional.empty());
        assertEquals(ArticleErrorCode.ARTICLE_NOT_FOUND, errorOf(() -> service.get(99L, AUTHOR)));
    }

    @Test
    void 인식_기록이_없으면_빈_값() {
        noSuggestion();
        assertTrue(service.get(ARTICLE, AUTHOR).isEmpty());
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

        var res = service.choose(ARTICLE, AUTHOR, "01014004", null);

        assertEquals("01014004", mine.getCode());
        assertEquals("일반비빔밥", mine.getLabel()); // 이름은 서버 메뉴 목록에서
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
        assertEquals("일반비빔밥", res.current().label());
        assertEquals(3, res.candidates().size());
    }

    @Test
    void 다_아니에요는_기록을_지우고_DISMISSED() {
        MealSuggestion s = pending();
        s.confirm("01014004"); // 고른 뒤 마음이 바뀜

        var res = service.choose(ARTICLE, AUTHOR, null, null);

        verify(logs).deleteByArticle_Id(ARTICLE);
        assertEquals(MealSuggestionStatus.DISMISSED, s.getStatus());
        assertNull(s.getChosenCode());
        assertEquals(MealSuggestionStatus.DISMISSED, res.status());
        assertNull(res.current());
    }

    @Test
    void 후보에도_메뉴_목록에도_없는_코드는_400() {
        MealSuggestion s = pending();
        for (String bad : List.of("99999999", "00000000", "00000001", "spoon", "15011018", "")) {
            assertEquals(ArticleErrorCode.INVALID_MEAL_CANDIDATE, errorOf(() -> service.choose(ARTICLE, AUTHOR, bad, null)), bad);
        }
        assertEquals(MealSuggestionStatus.PENDING, s.getStatus());
        verify(logs, never()).save(any());
        verify(logs, never()).deleteByArticle_Id(anyLong());
    }

    @Test
    void 목록에_없는_이름은_직접_적은_메뉴로_기록한다() {
        MealSuggestion s = pending();

        var res = service.choose(ARTICLE, AUTHOR, null, "  와플스 시나몬와플 ", null);

        assertTrue(res.current().code().startsWith("U"));
        assertEquals(16, res.current().code().length());
        assertEquals("와플스 시나몬와플", res.current().label());
        assertEquals(MealSuggestionStatus.CONFIRMED, s.getStatus());
        assertEquals(res.current().code(), s.getChosenCode());
        verify(logs, times(2)).save(any()); // 글쓴이 + 태그된 사람
        // 띄어쓰기·전각이 달라도 같은 메뉴로 묶인다
        assertEquals(res.current().code(), MenuName.customCode("와플스시나몬와플"));
    }

    @Test
    void 직접_적은_이름이_목록_이름이나_다른_이름이면_목록_메뉴로_기록한다() {
        pending();
        assertEquals("91010001", service.choose(ARTICLE, AUTHOR, null, "와플", null).current().code());
        assertEquals("02011027", service.choose(ARTICLE, AUTHOR, null, "짜 장 면", null).current().code());
        assertEquals("자장면", service.choose(ARTICLE, AUTHOR, null, "짜장면", null).current().label());
        // 여러 메뉴에 걸리는 다른 이름("케이크")은 맞추지 않고 직접 적은 메뉴로 둔다
        assertTrue(service.choose(ARTICLE, AUTHOR, null, "케이크", null).current().code().startsWith("U"));
    }

    @Test
    void 받을_수_없는_이름과_코드_이름_함께는_400() {
        MealSuggestion s = pending();
        for (String bad : List.of("", "   ", "가".repeat(21), "와플🧇", "<b>와플</b>", "---", "\u3164", "\u3164 \uFFA0")) {
            assertEquals(ArticleErrorCode.INVALID_CUSTOM_MENU_NAME, errorOf(() -> service.choose(ARTICLE, AUTHOR, null, bad, null)), bad);
        }
        assertEquals(ArticleErrorCode.INVALID_MEAL_CANDIDATE, errorOf(() -> service.choose(ARTICLE, AUTHOR, "01011001", "와플", null)));
        assertEquals(MealSuggestionStatus.PENDING, s.getStatus());
        verify(logs, never()).save(any());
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
    void 같은_음식_후보는_신뢰도가_높은_하나만_남긴다() {
        // 메밀국수·냉모밀은 같은 음식(menu/same-dish.tsv). 사진 후보 3칸 중 2칸을 같은 음식이 차지하지 않게 한다
        noSuggestion();
        var raw = List.of(
                new FoodCandidate("02011012", "메밀국수", 0.5),
                new FoodCandidate("96010013", "냉모밀", 0.3),
                new FoodCandidate("01011001", "쌀밥", 0.1));
        service.saveInference(ARTICLE, inferred(InferenceResultDto.UNKNOWN_CODE, raw));
        ArgumentCaptor<MealSuggestion> c = ArgumentCaptor.forClass(MealSuggestion.class);
        verify(suggestions).saveAndFlush(c.capture());
        assertEquals(List.of(raw.get(0), raw.get(2)), c.getValue().getCandidates());
    }

    @Test
    void 묶인_음식이라도_목록에서_직접_고를_수_있다() {
        // 후보에는 메밀국수만 남아도 사람이 고르는 메뉴 목록은 그대로라 냉모밀을 고를 수 있다
        MealSuggestion s = MealSuggestion.pending(article, List.of(new FoodCandidate("02011012", "메밀국수", 0.5)));
        when(suggestions.findByArticle_Id(ARTICLE)).thenReturn(Optional.of(s));
        when(suggestions.lockByArticleId(ARTICLE)).thenReturn(Optional.of(s));
        var res = service.choose(ARTICLE, AUTHOR, "96010013", null);
        assertEquals("96010013", res.current().code());
    }

    @Test
    void decided가_있으면_같은_트랜잭션에서_식사_기록도() {
        noSuggestion();
        assertTrue(service.saveInference(ARTICLE, inferred("04017001", cands)));
        verify(suggestions).lockByArticleId(ARTICLE);
        verify(logs, times(2)).save(any()); // 글쓴이 + 태그된 사용자
    }

    @Test
    void 후보도_decided도_없으면_식사_기록_없이_인식만_끝난_행() {
        noSuggestion();
        assertFalse(service.saveInference(ARTICLE, inferred(InferenceResultDto.UNKNOWN_CODE, List.of())));
        ArgumentCaptor<MealSuggestion> c = ArgumentCaptor.forClass(MealSuggestion.class);
        verify(suggestions).saveAndFlush(c.capture());
        assertEquals(MealAnalysisStatus.SUCCEEDED, c.getValue().getAnalysisStatus());
        assertEquals(MealSuggestionStatus.PENDING, c.getValue().getStatus());
        assertTrue(c.getValue().getCandidates().isEmpty());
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
        assertEquals(MealAnalysisStatus.SUCCEEDED, dismissed.getAnalysisStatus());
        verify(suggestions, never()).saveAndFlush(any());
        verify(logs, never()).save(any());
    }

    @Test
    void 고르기는_먼저_행을_잠근다() {
        pending();
        service.choose(ARTICLE, AUTHOR, "01014004", null);
        var order = inOrder(suggestions, articles, logs);
        order.verify(suggestions).lockByArticleId(ARTICLE);
        order.verify(articles).findByIdForUpdate(ARTICLE); // 후보 → 글 순서(태그 수락과 차례로, #350)
        verify(suggestions, never()).findByArticle_Id(anyLong());
    }

    @Test
    void 신뢰도가_아주_낮은_후보는_버린다() {
        noSuggestion();
        var junk = List.of(new FoodCandidate("04017001", "된장찌개", 0.01),
                new FoodCandidate("01014004", "김밥", 0.0), new FoodCandidate("01011001", "쌀밥", 0.019));
        assertFalse(service.saveInference(ARTICLE, inferred(InferenceResultDto.UNKNOWN_CODE, junk)));
        ArgumentCaptor<MealSuggestion> j = ArgumentCaptor.forClass(MealSuggestion.class);
        verify(suggestions).saveAndFlush(j.capture());
        assertTrue(j.getValue().getCandidates().isEmpty());
        reset(suggestions);
        noSuggestion();

        var mixed = List.of(new FoodCandidate("04017001", "된장찌개", 0.3), new FoodCandidate("01014004", "김밥", 0.01));
        assertTrue(service.saveInference(ARTICLE, inferred(InferenceResultDto.UNKNOWN_CODE, mixed)));
        ArgumentCaptor<MealSuggestion> c = ArgumentCaptor.forClass(MealSuggestion.class);
        verify(suggestions).saveAndFlush(c.capture());
        assertEquals(List.of("04017001"), c.getValue().getCandidates().stream().map(FoodCandidate::code).toList());
    }

    @Test
    void 후보에_없어도_메뉴_목록에_있으면_직접_고른다() {
        MealSuggestion s = pending();
        var res = service.choose(ARTICLE, AUTHOR, "02011027", null); // 자장면: 후보 3개에 없음

        ArgumentCaptor<MealLog> c = ArgumentCaptor.forClass(MealLog.class);
        verify(logs, times(2)).save(c.capture()); // 글쓴이 + 태그된 사용자
        assertTrue(c.getAllValues().stream().allMatch(l -> "02011027".equals(l.getCode()) && "자장면".equals(l.getLabel())
                && l.getConfidence() == 1.0));
        assertEquals(MealSuggestionStatus.CONFIRMED, s.getStatus());
        assertEquals("02011027", s.getChosenCode());
        assertEquals("자장면", res.current().label());
        assertEquals(1, res.revision());
        assertEquals(cands, res.candidates()); // 후보는 그대로 둔다
    }

    @Test
    void 인식_기록이_없는_글도_직접_고르면_행을_만든다() {
        noSuggestion();
        when(suggestions.saveAndFlush(any())).thenAnswer(i -> i.getArgument(0));

        var res = service.choose(ARTICLE, AUTHOR, "04017001", null);

        ArgumentCaptor<MealSuggestion> c = ArgumentCaptor.forClass(MealSuggestion.class);
        verify(suggestions).saveAndFlush(c.capture());
        assertEquals(MealAnalysisStatus.SKIPPED, c.getValue().getAnalysisStatus());
        assertEquals(MealSuggestionStatus.CONFIRMED, res.status());
        assertEquals(MealAnalysisStatus.SKIPPED, res.analysis());
        assertEquals("된장찌개", res.current().label());
        assertEquals(1, res.revision());
        assertTrue(res.candidates().isEmpty());
    }

    @Test
    void 고를_때마다_revision이_오르고_예전_revision이면_409() {
        MealSuggestion s = pending();
        assertEquals(1, service.choose(ARTICLE, AUTHOR, "01014004", 0).revision());
        assertEquals(2, service.choose(ARTICLE, AUTHOR, null, 1).revision());

        clearInvocations(logs);
        // 다른 기기는 아직 revision 1 을 들고 있다
        assertEquals(ArticleErrorCode.MEAL_SUGGESTION_CONFLICT, errorOf(() -> service.choose(ARTICLE, AUTHOR, "02011027", 1)));
        assertEquals(MealSuggestionStatus.DISMISSED, s.getStatus());
        assertEquals(2, s.getRevision());
        verify(logs, never()).save(any());
        verify(logs, never()).deleteByArticle_Id(anyLong());

        // revision 을 주지 않으면 검사하지 않는다(예전 화면)
        assertEquals(3, service.choose(ARTICLE, AUTHOR, "02011027", null).revision());
    }

    @Test
    void 행이_없는_글에_revision_0이_아니면_409() {
        noSuggestion();
        assertEquals(ArticleErrorCode.MEAL_SUGGESTION_CONFLICT, errorOf(() -> service.choose(ARTICLE, AUTHOR, "04017001", 2)));
        verify(suggestions, never()).saveAndFlush(any());
    }

    @Test
    void 직접_고친_뒤_늦게_온_인식_결과는_기록을_바꾸지_않는다() {
        MealSuggestion s = MealSuggestion.analyzing(article, MealAnalysisStatus.PROCESSING);
        when(suggestions.lockByArticleId(ARTICLE)).thenReturn(Optional.of(s));
        service.choose(ARTICLE, AUTHOR, "02011027", null);
        clearInvocations(logs);

        assertFalse(service.saveInference(ARTICLE, inferred("04017001", cands)));
        assertEquals("02011027", s.getChosenCode());
        assertTrue(s.getCandidates().isEmpty());
        assertEquals(MealAnalysisStatus.SUCCEEDED, s.getAnalysisStatus());
        verify(logs, never()).save(any());
    }

    @Test
    void 작업_상태는_행이_없으면_만들고_끝난_뒤에는_되돌리지_않는다() {
        noSuggestion();
        service.markAnalysis(ARTICLE, MealAnalysisStatus.PENDING);
        ArgumentCaptor<MealSuggestion> c = ArgumentCaptor.forClass(MealSuggestion.class);
        verify(suggestions).saveAndFlush(c.capture());
        MealSuggestion s = c.getValue();
        assertEquals(MealAnalysisStatus.PENDING, s.getAnalysisStatus());
        assertEquals(MealSuggestionStatus.PENDING, s.getStatus());

        when(suggestions.lockByArticleId(ARTICLE)).thenReturn(Optional.of(s));
        service.markAnalysis(ARTICLE, MealAnalysisStatus.PROCESSING);
        assertEquals(MealAnalysisStatus.PROCESSING, s.getAnalysisStatus());
        service.markAnalysis(ARTICLE, MealAnalysisStatus.FAILED);
        assertEquals(MealAnalysisStatus.FAILED, s.getAnalysisStatus());
        // 재시도 큐에서 성공
        service.saveInference(ARTICLE, inferred(InferenceResultDto.UNKNOWN_CODE, cands));
        assertEquals(MealAnalysisStatus.SUCCEEDED, s.getAnalysisStatus());
        assertEquals(cands, s.getCandidates());
        // 같은 작업이 두 번 와서 늦게 PROCESSING·FAILED 를 남기려 해도 그대로
        service.markAnalysis(ARTICLE, MealAnalysisStatus.PROCESSING);
        service.markAnalysis(ARTICLE, MealAnalysisStatus.FAILED);
        assertEquals(MealAnalysisStatus.SUCCEEDED, s.getAnalysisStatus());
    }

    @Test
    void 글이_지워졌으면_작업_상태를_남기지_않는다() {
        noSuggestion();
        when(articles.findById(ARTICLE)).thenReturn(Optional.empty());
        assertDoesNotThrow(() -> service.markAnalysis(ARTICLE, MealAnalysisStatus.PROCESSING));
        verify(suggestions, never()).saveAndFlush(any());
    }

    @Test
    void 오래_멈춘_인식은_FAILED로_보인다() {
        MealSuggestion s = MealSuggestion.analyzing(article, MealAnalysisStatus.PROCESSING);
        when(suggestions.findByArticle_Id(ARTICLE)).thenReturn(Optional.of(s));
        org.springframework.test.util.ReflectionTestUtils.setField(s, "updatedAt", LocalDateTime.now().minusMinutes(3));
        assertEquals(MealAnalysisStatus.PROCESSING, service.get(ARTICLE, AUTHOR).orElseThrow().analysis());

        org.springframework.test.util.ReflectionTestUtils.setField(s, "updatedAt",
                LocalDateTime.now().minus(MealSuggestionService.STALE_ANALYSIS).minusSeconds(5));
        assertEquals(MealAnalysisStatus.FAILED, service.get(ARTICLE, AUTHOR).orElseThrow().analysis());
        assertEquals(MealAnalysisStatus.PROCESSING, s.getAnalysisStatus()); // 저장값은 그대로
    }

    @Test
    void 메뉴_목록은_524개이고_식별불가와_시험용_코드가_없다() {
        var catalog = new MenuCatalog();
        assertEquals(524, catalog.size()); // 원래 401 + 더한 메뉴 97(#454) + 일식·양식 26(#482)
        assertEquals("된장찌개", catalog.labelOf("04017001").orElseThrow());
        for (String bad : List.of("00000000", "00000001", "00000002", "spoon", "15011018", "15011019")) {
            assertTrue(catalog.labelOf(bad).isEmpty(), bad);
        }
        assertTrue(catalog.labelOf(null).isEmpty());
    }

    @Test
    void 일식_양식_메뉴를_이름과_다른_이름으로_찾는다() {
        var catalog = new MenuCatalog();
        assertEquals("93010014", catalog.codeOfName("까르보나라").orElseThrow());
        assertEquals("93010014", catalog.codeOfName("Carbonara").orElseThrow());
        assertEquals("96010011", catalog.codeOfName("규가츠").orElseThrow());
        assertEquals("96010003", catalog.codeOfName("카츠동").orElseThrow());
        assertEquals("93010023", catalog.codeOfName("화덕 피자").orElseThrow());
        assertEquals("06012010", catalog.codeOfName("함박스테이크").orElseThrow()); // 같은 요리라 새 메뉴 대신 다른 이름
    }

    @Test
    void 저장된_후보_JSON의_모르는_필드는_무시() {
        var conv = new com.example.timetoeat.domain.article.entity.MealSuggestionCandidatesConverter();
        var read = conv.convertToEntityAttribute("[{\"code\":\"01011001\",\"label\":\"쌀밥\",\"confidence\":0.4,\"image\":\"x.jpg\"}]");
        assertEquals(List.of(new FoodCandidate("01011001", "쌀밥", 0.4)), read);
        assertEquals(read, conv.convertToEntityAttribute(conv.convertToDatabaseColumn(read)));
    }
}
