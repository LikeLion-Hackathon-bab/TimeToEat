package com.example.timetoeat.domain.article.service;

import com.example.timetoeat.domain.article.dto.ai.FoodCandidate;
import com.example.timetoeat.domain.article.dto.ai.FoodItem;
import com.example.timetoeat.domain.article.dto.ai.InferenceResultDto;
import com.example.timetoeat.domain.article.dto.ai.MealExtraCandidate;
import com.example.timetoeat.domain.article.entity.Article;
import com.example.timetoeat.domain.article.entity.MealExtra;
import com.example.timetoeat.domain.article.entity.MealExtraCandidatesConverter;
import com.example.timetoeat.domain.article.entity.MealExtraKind;
import com.example.timetoeat.domain.article.entity.MealLog;
import com.example.timetoeat.domain.article.entity.MealSuggestion;
import com.example.timetoeat.domain.article.exception.ArticleErrorCode;
import com.example.timetoeat.domain.article.repository.ArticleRepository;
import com.example.timetoeat.domain.article.repository.ArticleTagRepository;
import com.example.timetoeat.domain.article.repository.MealExtraRepository;
import com.example.timetoeat.domain.article.repository.MealLogRepository;
import com.example.timetoeat.domain.article.repository.MealSuggestionRepository;
import com.example.timetoeat.domain.member.entity.MemberEntity;
import com.example.timetoeat.domain.recommendation.service.MenuProfiles;
import com.example.timetoeat.global.error.exception.CustomException;
import jakarta.persistence.EntityManager;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import tools.jackson.databind.ObjectMapper;

import java.time.Clock;
import java.time.LocalTime;
import java.time.ZoneId;
import java.time.ZonedDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.*;

/** 같이 먹은 메뉴: 인식 items 를 후보로 저장, PUT 으로 목록 바꾸기, 대표가 바뀌거나 "다 아니에요"면 정리. */
class MealExtrasServiceTest {
    private static final ZoneId KST = ZoneId.of("Asia/Seoul");
    private static final ZonedDateTime NOW = ZonedDateTime.of(2026, 12, 10, 13, 0, 0, 0, KST);
    private static final long ARTICLE = 10L, AUTHOR = 1L, OTHER = 3L;
    private static final String JJAJANG = "02011027", TANGSUYUK = "10012008", DANMUJI = "11011002", TOAST = "91010005";

    private final ArticleRepository articles = mock(ArticleRepository.class);
    private final MealLogRepository logs = mock(MealLogRepository.class);
    private final ArticleTagRepository tags = mock(ArticleTagRepository.class);
    private final MealSuggestionRepository suggestions = mock(MealSuggestionRepository.class);
    private final MealExtraRepository extras = mock(MealExtraRepository.class);
    private final EntityManager em = mock(EntityManager.class);
    private final ArticleAccess access = mock(ArticleAccess.class);
    private final ArticleAiCommandService mealLogService =
            new ArticleAiCommandService(articles, logs, tags, em, Clock.fixed(NOW.toInstant(), KST));
    private final MealSuggestionService service = new MealSuggestionService(articles, suggestions, logs, mealLogService,
            new MenuCatalog(), access, extras, new MealExtraKinds(new MenuProfiles(new ObjectMapper())));

    private Article article;
    private MemberEntity author;
    /** 저장소 흉내: saveAll 로 들어가고 deleteAllInBatch 로 빠진다 */
    private final List<MealExtra> stored = new ArrayList<>();

    @BeforeEach
    void setUp() {
        author = MemberEntity.builder().id(AUTHOR).build();
        article = mock(Article.class);
        when(article.getId()).thenReturn(ARTICLE);
        when(article.getAuthor()).thenReturn(author);
        when(article.getMealDate()).thenReturn(NOW.toLocalDate());
        when(article.getMealTime()).thenReturn(LocalTime.of(12, 0));
        when(articles.findById(ARTICLE)).thenReturn(Optional.of(article));
        when(articles.findByIdForUpdate(ARTICLE)).thenReturn(Optional.of(article));
        doThrow(new CustomException(ArticleErrorCode.NO_PERMISSION)).when(access).requireAuthorCanChange(eq(OTHER), any());
        when(tags.findTaggedMemberIds(ARTICLE)).thenReturn(List.of());
        when(logs.findByArticle_IdAndMember_Id(anyLong(), anyLong())).thenReturn(Optional.empty());
        when(em.getReference(eq(MemberEntity.class), anyLong())).thenAnswer(i -> MemberEntity.builder().id(i.getArgument(1)).build());
        when(extras.findByArticle_IdOrderByIdAsc(ARTICLE)).thenAnswer(i -> List.copyOf(stored));
        when(extras.saveAll(any())).thenAnswer(i -> {
            Iterable<MealExtra> it = i.getArgument(0);
            it.forEach(stored::add);
            return List.of();
        });
        doAnswer(i -> {
            Iterable<MealExtra> it = i.getArgument(0);
            it.forEach(stored::remove);
            return null;
        }).when(extras).deleteAllInBatch(any());
    }

    private MealSuggestion row() {
        MealSuggestion s = MealSuggestion.pending(article, List.of(new FoodCandidate(JJAJANG, "자장면", 0.8)),
                List.of(new MealExtraCandidate(TANGSUYUK, "탕수육", 0.41, MealExtraKind.MAIN)));
        when(suggestions.lockByArticleId(ARTICLE)).thenReturn(Optional.of(s));
        when(suggestions.findByArticle_Id(ARTICLE)).thenReturn(Optional.of(s));
        return s;
    }

    private void mainIs(String code, String label) {
        MealLog mine = MealLog.builder().article(article).member(author).code(code).label(label)
                .confidence(1.0).tsUtc(NOW.toInstant()).build();
        when(logs.findByArticle_IdAndMember_Id(ARTICLE, AUTHOR)).thenReturn(Optional.of(mine));
    }

    private static ArticleErrorCode errorOf(Runnable r) {
        return (ArticleErrorCode) assertThrows(CustomException.class, r::run).getBaseError();
    }

    private static InferenceResultDto inferred(String code, List<FoodItem> items) {
        return InferenceResultDto.of(code, code, 0.9, NOW.minusHours(1).toOffsetDateTime(),
                List.of(new FoodCandidate(code, code, 0.9))).withItems(items);
    }

    @Test
    void 인식_items_중_대표와_다른_코드만_종류와_함께_후보로_저장() {
        when(suggestions.lockByArticleId(ARTICLE)).thenReturn(Optional.empty());
        var items = List.of(
                new FoodItem(JJAJANG, "짜장면", 0.81, true),       // 대표와 같다 → 빼기
                new FoodItem(TANGSUYUK, "탕수육", 0.412345, false), // 식사 → MAIN
                new FoodItem(DANMUJI, "단무지", 0.3, false),        // 반찬 → SIDE, 이름은 서버 목록에서
                new FoodItem("00000000", "식별불가", 0.5, false),   // 음식 아님
                new FoodItem(TOAST, "토스트", 0.01, false));        // 너무 낮음
        service.saveInference(ARTICLE, inferred(JJAJANG, items));

        ArgumentCaptor<MealSuggestion> c = ArgumentCaptor.forClass(MealSuggestion.class);
        verify(suggestions).saveAndFlush(c.capture());
        assertEquals(List.of(
                new MealExtraCandidate(TANGSUYUK, "탕수육", 0.4123, MealExtraKind.MAIN),
                new MealExtraCandidate(DANMUJI, "단무지무침", 0.3, MealExtraKind.SIDE)), c.getValue().getExtraCandidates());
    }

    @Test
    void 대표와_같은_음식이나_서로_같은_음식은_같이_먹은_메뉴_후보에서_뺀다() {
        when(suggestions.lockByArticleId(ARTICLE)).thenReturn(Optional.empty());
        var items = List.of(
                new FoodItem("96010013", "냉모밀", 0.6, false),      // 대표 메밀국수와 같은 음식 → 빼기
                new FoodItem("04013024", "뼈해장국", 0.5, false),    // 남김
                new FoodItem("04013003", "감자탕", 0.4, false),      // 뼈해장국과 같은 음식 → 빼기
                new FoodItem(DANMUJI, "단무지", 0.3, false));
        service.saveInference(ARTICLE, inferred("02011012", items));

        ArgumentCaptor<MealSuggestion> c = ArgumentCaptor.forClass(MealSuggestion.class);
        verify(suggestions).saveAndFlush(c.capture());
        assertEquals(List.of("04013024", DANMUJI),
                c.getValue().getExtraCandidates().stream().map(MealExtraCandidate::code).toList());
    }

    @Test
    void items가_없는_옛_인식_서버면_후보도_없다() {
        when(suggestions.lockByArticleId(ARTICLE)).thenReturn(Optional.empty());
        service.saveInference(ARTICLE, InferenceResultDto.of(JJAJANG, "자장면", 0.9, NOW.toOffsetDateTime(), List.of()));
        ArgumentCaptor<MealSuggestion> c = ArgumentCaptor.forClass(MealSuggestion.class);
        verify(suggestions).saveAndFlush(c.capture());
        assertTrue(c.getValue().getExtraCandidates().isEmpty());
        verifyNoInteractions(extras);
    }

    @Test
    void 글쓴이가_먼저_골랐으면_고른_코드를_빼고_비어_있을_때만_채운다() {
        MealSuggestion s = MealSuggestion.pending(article, List.of());
        s.confirm(TANGSUYUK);
        when(suggestions.lockByArticleId(ARTICLE)).thenReturn(Optional.of(s));

        service.saveInference(ARTICLE, inferred(JJAJANG, List.of(
                new FoodItem(JJAJANG, "짜장면", 0.8, true), new FoodItem(TANGSUYUK, "탕수육", 0.4, false))));
        assertEquals(List.of(JJAJANG), s.getExtraCandidates().stream().map(MealExtraCandidate::code).toList());

        service.saveInference(ARTICLE, inferred(TOAST, List.of(new FoodItem(DANMUJI, "단무지", 0.5, false))));
        assertEquals(List.of(JJAJANG), s.getExtraCandidates().stream().map(MealExtraCandidate::code).toList()); // 그대로
        assertEquals(TANGSUYUK, s.getChosenCode());
    }

    @Test
    void 같이_먹은_메뉴를_저장하면_종류는_서버가_정하고_revision이_오른다() {
        MealSuggestion s = row();
        mainIs(JJAJANG, "자장면");

        var res = service.setExtras(ARTICLE, AUTHOR, List.of(TANGSUYUK, DANMUJI, TANGSUYUK), 0);

        assertEquals(1, res.revision());
        assertEquals(1, s.getRevision());
        assertEquals(List.of(TANGSUYUK, DANMUJI), res.extras().stream().map(e -> e.code()).toList());
        assertEquals(List.of(MealExtraKind.MAIN, MealExtraKind.SIDE), res.extras().stream().map(e -> e.kind()).toList());
        assertEquals("단무지무침", res.extras().get(1).label());

        // 같은 목록을 다시 보내면 바뀐 게 없어 revision 그대로(다시 보내도 결과가 같다)
        var again = service.setExtras(ARTICLE, AUTHOR, List.of(DANMUJI, TANGSUYUK), 1);
        assertEquals(1, again.revision());

        // 하나 빼기
        var less = service.setExtras(ARTICLE, AUTHOR, List.of(DANMUJI), 1);
        assertEquals(2, less.revision());
        assertEquals(List.of(DANMUJI), less.extras().stream().map(e -> e.code()).toList());
    }

    @Test
    void 잠금은_choose와_같이_후보_행_다음_글_행() {
        row();
        mainIs(JJAJANG, "자장면");
        service.setExtras(ARTICLE, AUTHOR, List.of(TANGSUYUK), null);
        var order = inOrder(suggestions, articles);
        order.verify(suggestions).lockByArticleId(ARTICLE);
        order.verify(articles).findByIdForUpdate(ARTICLE);
    }

    @Test
    void 막는_경우들() {
        row();
        // 대표가 없으면 409
        assertEquals(ArticleErrorCode.MEAL_EXTRA_NO_MAIN, errorOf(() -> service.setExtras(ARTICLE, AUTHOR, List.of(TANGSUYUK), 0)));
        mainIs(JJAJANG, "자장면");
        // 남의 글 403
        assertEquals(ArticleErrorCode.NO_PERMISSION, errorOf(() -> service.setExtras(ARTICLE, OTHER, List.of(TANGSUYUK), 0)));
        // 예전 revision 409
        assertEquals(ArticleErrorCode.MEAL_SUGGESTION_CONFLICT, errorOf(() -> service.setExtras(ARTICLE, AUTHOR, List.of(TANGSUYUK), 5)));
        // 대표와 같은 코드 400
        assertEquals(ArticleErrorCode.MEAL_EXTRA_SAME_AS_MAIN, errorOf(() -> service.setExtras(ARTICLE, AUTHOR, List.of(JJAJANG), 0)));
        // 없는 메뉴 코드 400
        assertEquals(ArticleErrorCode.INVALID_MEAL_CANDIDATE, errorOf(() -> service.setExtras(ARTICLE, AUTHOR, List.of("99999999"), 0)));
        // 6개 400
        assertEquals(ArticleErrorCode.INVALID_MEAL_CANDIDATE, errorOf(() -> service.setExtras(ARTICLE, AUTHOR,
                List.of("01011001", "01014004", "04017001", TANGSUYUK, DANMUJI, TOAST), 0)));
        verify(extras, never()).saveAll(any());
    }

    @Test
    void 인식_후보에만_있는_코드도_넣을_수_있다() {
        MealSuggestion s = MealSuggestion.pending(article, List.of(),
                List.of(new MealExtraCandidate("88880001", "새 메뉴", 0.5, MealExtraKind.SIDE)));
        when(suggestions.lockByArticleId(ARTICLE)).thenReturn(Optional.of(s));
        mainIs(JJAJANG, "자장면");
        var res = service.setExtras(ARTICLE, AUTHOR, List.of("88880001"), 0);
        assertEquals("새 메뉴", res.extras().get(0).label());
        assertEquals(MealExtraKind.SIDE, res.extras().get(0).kind()); // 메뉴 표에 없는 코드는 SIDE
    }

    @Test
    void 대표를_같이_먹은_메뉴에_있던_코드로_바꾸면_그_코드는_뺀다() {
        row();
        mainIs(JJAJANG, "자장면");
        service.choose(ARTICLE, AUTHOR, TANGSUYUK, null);
        verify(extras).deleteByArticleIdAndCode(ARTICLE, TANGSUYUK);
        verify(extras, never()).deleteByArticleId(anyLong());
    }

    @Test
    void 다_아니에요면_같이_먹은_메뉴도_지운다() {
        row();
        mainIs(JJAJANG, "자장면");
        var res = service.choose(ARTICLE, AUTHOR, null, null);
        verify(extras).deleteByArticleId(ARTICLE);
        assertTrue(res.extras().isEmpty());
    }

    @Test
    void 조회는_대표와_같은_코드를_extras와_extraCandidates에서_뺀다() {
        MealSuggestion s = MealSuggestion.pending(article, List.of(), List.of(
                new MealExtraCandidate(TANGSUYUK, "탕수육", 0.41, MealExtraKind.MAIN),
                new MealExtraCandidate(DANMUJI, "단무지무침", 0.3, MealExtraKind.SIDE)));
        when(suggestions.findByArticle_Id(ARTICLE)).thenReturn(Optional.of(s));
        stored.add(new MealExtra(article, TANGSUYUK, "탕수육", MealExtraKind.MAIN));
        stored.add(new MealExtra(article, TOAST, "토스트", MealExtraKind.MAIN));
        mainIs(TANGSUYUK, "탕수육");

        var res = service.get(ARTICLE, AUTHOR).orElseThrow();
        assertEquals(List.of(TOAST), res.extras().stream().map(e -> e.code()).toList());
        assertEquals(List.of(DANMUJI), res.extraCandidates().stream().map(MealExtraCandidate::code).toList());
    }

    @Test
    void 대표가_없으면_extras는_빈_목록_후보는_그대로() {
        row();
        var res = service.get(ARTICLE, AUTHOR).orElseThrow();
        assertTrue(res.extras().isEmpty());
        assertEquals(1, res.extraCandidates().size());
        verify(extras, never()).findByArticle_IdOrderByIdAsc(anyLong());
    }

    @Test
    void 사진을_바꾸면_후보도_비운다() {
        MealSuggestion s = row();
        s.resetForNewPhoto();
        assertTrue(s.getExtraCandidates().isEmpty());
    }

    @Test
    void 후보_JSON은_모르는_필드를_무시하고_되읽힌다() {
        var conv = new MealExtraCandidatesConverter();
        var read = conv.convertToEntityAttribute(
                "[{\"code\":\"10012008\",\"label\":\"탕수육\",\"confidence\":0.4,\"kind\":\"MAIN\",\"bbox\":[1,2,3,4]}]");
        assertEquals(List.of(new MealExtraCandidate(TANGSUYUK, "탕수육", 0.4, MealExtraKind.MAIN)), read);
        assertEquals(read, conv.convertToEntityAttribute(conv.convertToDatabaseColumn(read)));
        assertEquals(List.of(), conv.convertToEntityAttribute("[]"));
        // 다섯 개, 긴 이름이어도 열(1000자)에 들어간다
        var five = new ArrayList<MealExtraCandidate>();
        for (int i = 0; i < MealSuggestionService.MAX_EXTRAS; i++) {
            five.add(new MealExtraCandidate("1001200" + i, "가".repeat(100), 0.1234, MealExtraKind.SIDE));
        }
        assertTrue(conv.convertToDatabaseColumn(five).length() <= 1000);
    }
}
