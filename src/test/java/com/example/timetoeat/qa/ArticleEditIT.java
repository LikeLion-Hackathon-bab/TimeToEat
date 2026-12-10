package com.example.timetoeat.qa;

import com.example.timetoeat.domain.article.dto.ai.FoodCandidate;
import com.example.timetoeat.domain.article.dto.ai.InferenceResultDto;
import com.example.timetoeat.domain.article.service.ArticleTagService;
import com.example.timetoeat.domain.member.entity.MemberEntity;
import com.example.timetoeat.global.auth.dto.Oauth2UserInfo;
import com.example.timetoeat.global.auth.model.CustomOauth2User;
import com.example.timetoeat.global.auth.model.Role;
import com.example.timetoeat.infra.ai.AiGateway;
import com.example.timetoeat.infra.ai.ArticleImageFetcher;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.request.RequestPostProcessor;

import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.Timestamp;
import java.time.LocalDateTime;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

import static org.hamcrest.Matchers.*;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.when;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.authentication;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

/**
 * 식사 인증 글 고치기(#423). 사진·끼니·식당·태그를 바꾸고, 좋아요·댓글은 그대로다.
 * 사진을 바꾸면 메뉴 인식을 다시 돌리고, 옛 사진 인식이 늦게 끝나도 새 글을 덮지 않는다.
 * AI 서버와 사진 내려받기만 대역이고 나머지는 실제 MySQL 에 쓴다.
 */
@AutoConfigureMockMvc
@TestPropertySource(properties = {"app.ai.outbound-key=qa-ai-key", "app.ai.food-retry-delays-millis=50,50"})
class ArticleEditIT extends QaIntegrationSupport {
    @Autowired MockMvc mvc;
    @Autowired ArticleTagService tagService;
    @Autowired ObjectMapper om;
    @MockitoBean AiGateway ai;
    @MockitoBean ArticleImageFetcher imageFetcher;

    /** 내려받은 임시 파일 → 원래 사진 주소. 대역 AI 가 어떤 사진인지 알게 한다. */
    private final ConcurrentHashMap<String, String> fileToUrl = new ConcurrentHashMap<>();
    /** 이 주소의 사진 받기를 붙잡아 둔다(늦게 끝나는 인식). */
    private final ConcurrentHashMap<String, CountDownLatch> holds = new ConcurrentHashMap<>();
    /** 사진 주소 → 대역 AI 가 돌려줄 메뉴 코드. */
    private final ConcurrentHashMap<String, String> foodOf = new ConcurrentHashMap<>();

    @BeforeEach
    void fakeAi() throws Exception {
        when(imageFetcher.fetch(anyString())).thenAnswer(i -> {
            String url = i.getArgument(0);
            CountDownLatch hold = holds.get(url);
            if (hold != null) hold.await(10, TimeUnit.SECONDS);
            Path p = Files.createTempFile("qa-edit-", ".jpg");
            fileToUrl.put(p.toString(), url);
            return p;
        });
        when(ai.inferFoodSync(anyLong(), anyLong(), anyString(), any())).thenAnswer(i -> {
            String url = fileToUrl.get((String) i.getArgument(2));
            String code = foodOf.getOrDefault(url, "04017001");
            return InferenceResultDto.of(code, "메뉴" + code, 0.9, OffsetDateTime.now(ZoneOffset.ofHours(9)),
                    List.of(new FoodCandidate(code, "메뉴" + code, 0.9)));
        });
    }

    private RequestPostProcessor as(long memberId) {
        var user = new CustomOauth2User(Oauth2UserInfo.fromJwt(memberId, "qa", "qa@qa.test", Role.ROLE_MEMBER));
        return authentication(new UsernamePasswordAuthenticationToken(user, null, user.getAuthorities()));
    }

    private static String url(long memberId, String name) {
        return "https://cdn.example.com/articles/" + memberId + "/" + name + ".jpg";
    }

    private static String ids(long... tagged) {
        StringBuilder s = new StringBuilder();
        for (long t : tagged) s.append(s.isEmpty() ? "" : ",").append(t);
        return s.toString();
    }

    private long create(long author, String imageUrl, String mealTime, long... tagged) throws Exception {
        String location = mvc.perform(post("/api/v1/articles").with(as(author)).with(csrf())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"imageUrl\":\"" + imageUrl + "\",\"mealTime\":\"" + mealTime + "\",\"method\":\"CAMERA\","
                                + "\"taggedMemberIds\":[" + ids(tagged) + "]}"))
                .andExpect(status().isCreated())
                .andReturn().getResponse().getHeader("Location");
        return Long.parseLong(location.substring(location.lastIndexOf('/') + 1));
    }

    private JsonNode detail(long articleId, long me) throws Exception {
        return om.readTree(mvc.perform(get("/api/v1/articles/" + articleId).with(as(me)))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString());
    }

    private ResultActions edit(long articleId, long me, long version, String imageUrl, String method, String mealTime,
                               String restaurantJson, long... tagged) throws Exception {
        return mvc.perform(put("/api/v1/articles/" + articleId).with(as(me)).with(csrf())
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"version\":" + version + ",\"imageUrl\":\"" + imageUrl + "\","
                        + (method == null ? "" : "\"method\":\"" + method + "\",")
                        + "\"mealTime\":\"" + mealTime + "\",\"restaurant\":" + restaurantJson + ","
                        + "\"taggedMemberIds\":[" + ids(tagged) + "]}"));
    }

    private static final String KIMBAP_HEAVEN = "{\"placeId\":\"123\",\"query\":\"김밥천국 강남\",\"label\":\"김밥천국 강남점\",\"placeName\":\"무시됨\",\"x\":127.02,\"y\":37.5}";

    private long tagId(long articleId, long memberId) {
        return jdbc.queryForObject("select id from article_tag where article_id=? and tagged_member_id=?",
                Long.class, articleId, memberId);
    }

    private String tagStatus(long articleId, long memberId) {
        return jdbc.queryForObject("select status from article_tag where article_id=? and tagged_member_id=?",
                String.class, articleId, memberId);
    }

    private int mealLogs(long articleId, long memberId) {
        return jdbc.queryForObject("select count(*) from meal_log where article_id=? and member_id=?",
                Integer.class, articleId, memberId);
    }

    private String mealCode(long articleId, long memberId) {
        return jdbc.queryForObject("select code from meal_log where article_id=? and member_id=?",
                String.class, articleId, memberId);
    }

    private void awaitAnalysis(long articleId, String status) throws InterruptedException {
        long until = System.currentTimeMillis() + 10_000;
        while (System.currentTimeMillis() < until) {
            var rows = jdbc.queryForList("select analysis_status from meal_suggestion where article_id=?", String.class, articleId);
            if (rows.contains(status)) return;
            Thread.sleep(50);
        }
        fail("analysis_status 가 " + status + " 가 되지 않았다");
    }

    private void awaitMealCode(long articleId, long memberId, String code) throws InterruptedException {
        long until = System.currentTimeMillis() + 10_000;
        while (System.currentTimeMillis() < until) {
            var rows = jdbc.queryForList("select code from meal_log where article_id=? and member_id=?", String.class, articleId, memberId);
            if (rows.contains(code)) return;
            Thread.sleep(50);
        }
        fail("meal_log 가 " + code + " 가 되지 않았다");
    }

    /** E2E-05: 식당·태그를 고쳐도 좋아요·댓글은 그대로, version 이 오르고 "수정됨" 시각이 생긴다. */
    @Test
    void editRestaurantAndTagsKeepsLikesAndComments() throws Exception {
        MemberEntity a = member("고치는글쓴이"), b = member("빠질친구"), c = member("새로태그"), d = member("남");
        befriend(a, b); befriend(a, c); befriend(a, d);
        long id = create(a.getId(), url(a.getId(), "lunch"), "12:00:00", b.getId());
        awaitAnalysis(id, "SUCCEEDED");
        tagService.accept(tagId(id, b.getId()), b.getId());
        assertEquals(1, mealLogs(id, b.getId()));
        mvc.perform(put("/api/v1/articles/" + id + "/like").with(as(b.getId())).with(csrf())).andExpect(status().isOk());
        mvc.perform(post("/api/v1/articles/" + id + "/comments").with(as(b.getId())).with(csrf())
                .contentType(MediaType.APPLICATION_JSON).content("{\"content\":\"맛있겠다\"}")).andExpect(status().isCreated());

        JsonNode before = detail(id, a.getId());
        long v0 = before.get("version").asLong();
        assertTrue(before.get("editedAt").isNull());

        // 남의 글 403, 없는 글 404
        edit(id, d.getId(), v0, url(a.getId(), "lunch"), null, "12:00:00", KIMBAP_HEAVEN)
                .andExpect(status().isForbidden());
        edit(999_999_999L, a.getId(), 0, url(a.getId(), "lunch"), null, "12:00:00", KIMBAP_HEAVEN)
                .andExpect(status().isNotFound());

        edit(id, a.getId(), v0, url(a.getId(), "lunch"), null, "12:00:00", KIMBAP_HEAVEN, c.getId())
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.version").value(v0 + 1))
                .andExpect(jsonPath("$.editedAt").value(notNullValue()))
                .andExpect(jsonPath("$.photoChanged").value(false));

        JsonNode after = detail(id, a.getId());
        assertEquals("김밥천국 강남점", after.get("restaurant").get("label").asText());
        assertEquals("김밥천국 강남", after.get("restaurant").get("query").asText());
        assertEquals("https://place.map.kakao.com/123", after.get("restaurant").get("placeUrl").asText());
        assertFalse(after.get("restaurant").has("placeName"));
        assertEquals(1, after.get("likeCount").asInt());
        assertEquals(1, after.get("commentCount").asInt());
        assertFalse(after.get("editedAt").isNull());
        assertEquals(v0 + 1, after.get("version").asLong());
        // B는 빠지고 이 글로 생긴 B 기록도 지운다. 글쓴이 기록은 그대로. C는 대기 태그.
        assertEquals("WITHDRAWN", tagStatus(id, b.getId()));
        assertEquals(0, mealLogs(id, b.getId()));
        assertEquals(1, mealLogs(id, a.getId()));
        assertEquals("PENDING", tagStatus(id, c.getId()));
        // C에게 태그 요청 알림(커밋 뒤 다른 스레드)
        long until = System.currentTimeMillis() + 5_000;
        int noti = 0;
        while (System.currentTimeMillis() < until && noti == 0) {
            noti = jdbc.queryForObject("select count(*) from notification where receiver_id=? and type='POST_TAGGED'",
                    Integer.class, c.getId());
            if (noti == 0) Thread.sleep(50);
        }
        assertEquals(1, noti);

        // 같은 옛 version 으로 다시 보내면 409(다른 기기에서 먼저 고친 경우)
        edit(id, a.getId(), v0, url(a.getId(), "lunch"), null, "12:00:00", "null")
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("ARTICLE_EDIT_CONFLICT"));
        // 바뀐 게 없으면 version 도 그대로
        edit(id, a.getId(), v0 + 1, url(a.getId(), "lunch"), null, "12:00:00", KIMBAP_HEAVEN, c.getId())
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.version").value(v0 + 1));
        // 식당 빼기
        edit(id, a.getId(), v0 + 1, url(a.getId(), "lunch"), null, "12:00:00", "null", c.getId())
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.version").value(v0 + 2));
        assertTrue(detail(id, a.getId()).get("restaurant").isNull());
    }

    /**
     * 화면은 상세의 editTagMemberIds 로 태그를 다시 보낸다. 대기 중인 태그도 들어 있어 식당만 고쳐도 대기 태그가
     * 빠지지 않는다(재리뷰 지적). taggedMemberIds 는 여전히 수락한 사람만, 다른 사람에게는 editTagMemberIds 가 없다.
     */
    @Test
    void pendingTagSurvivesRestaurantOnlyEdit() throws Exception {
        MemberEntity a = member("대기글쓴이"), b = member("대기친구"), c = member("수락한친구");
        befriend(a, b); befriend(a, c);
        long id = create(a.getId(), url(a.getId(), "pending"), "12:00:00", b.getId(), c.getId());
        tagService.accept(tagId(id, c.getId()), c.getId());

        JsonNode mine = detail(id, a.getId());
        assertEquals(List.of(c.getId()), om.convertValue(mine.get("taggedMemberIds"), om.getTypeFactory()
                .constructCollectionType(List.class, Long.class)));
        List<Long> editTags = om.convertValue(mine.get("editTagMemberIds"),
                om.getTypeFactory().constructCollectionType(List.class, Long.class));
        assertEquals(java.util.Set.of(b.getId(), c.getId()), new java.util.HashSet<>(editTags));
        assertTrue(detail(id, c.getId()).get("editTagMemberIds").isNull(), "글쓴이가 아니면 주지 않는다");

        long[] send = editTags.stream().mapToLong(Long::longValue).toArray();
        edit(id, a.getId(), mine.get("version").asLong(), url(a.getId(), "pending"), null, "12:00:00",
                KIMBAP_HEAVEN, send)
                .andExpect(status().isOk());
        assertEquals("PENDING", tagStatus(id, b.getId()));
        assertEquals("ACCEPTED", tagStatus(id, c.getId()));
        mvc.perform(post("/api/v1/article-tags/" + tagId(id, b.getId()) + "/accept").with(as(b.getId())).with(csrf()))
                .andExpect(status().isOk());
    }

    /** 거절하거나 스스로 푼 친구는 다시 태그하지 못한다. 글쓴이가 뺀 친구는 다시 넣을 수 있다. 친구 아닌 회원은 400. */
    @Test
    void retagRules() throws Exception {
        MemberEntity a = member("태그글쓴이"), b = member("거절친구"), c = member("뺐다넣을친구"), stranger = member("모르는사람");
        befriend(a, b); befriend(a, c);
        long id = create(a.getId(), url(a.getId(), "dinner"), "00:00:01", b.getId(), c.getId());
        mvc.perform(post("/api/v1/article-tags/" + tagId(id, b.getId()) + "/reject").with(as(b.getId())).with(csrf()))
                .andExpect(status().isOk());
        long v = detail(id, a.getId()).get("version").asLong();

        // 거절한 B를 그대로 목록에 두면 409
        edit(id, a.getId(), v, url(a.getId(), "dinner"), null, "00:00:01", "null", b.getId(), c.getId())
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("TAG_REFUSED"));
        // 친구가 아니면 400
        edit(id, a.getId(), v, url(a.getId(), "dinner"), null, "00:00:01", "null", c.getId(), stranger.getId())
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("TAG_NOT_FRIEND"));
        assertEquals(v, detail(id, a.getId()).get("version").asLong(), "실패한 고치기는 아무것도 바꾸지 않는다");

        // C 빼기 → 다시 넣기
        edit(id, a.getId(), v, url(a.getId(), "dinner"), null, "00:00:01", "null")
                .andExpect(status().isOk());
        assertEquals("WITHDRAWN", tagStatus(id, c.getId()));
        assertEquals("DECLINED", tagStatus(id, b.getId()), "이미 끝난 태그는 그대로");
        edit(id, a.getId(), v + 1, url(a.getId(), "dinner"), null, "00:00:01", "null", c.getId())
                .andExpect(status().isOk());
        assertEquals("PENDING", tagStatus(id, c.getId()));
        mvc.perform(post("/api/v1/article-tags/" + tagId(id, c.getId()) + "/accept").with(as(c.getId())).with(csrf()))
                .andExpect(status().isOk()).andExpect(jsonPath("$.status").value("ACCEPTED"));

        // 나만 보기로 바꾸면 새로 태그할 수 없다(글 작성과 같은 규칙). 이미 있던 C 태그는 그대로 두고 식당은 고친다.
        MemberEntity d = member("나만보기친구");
        befriend(a, d);
        mvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders
                        .patch("/api/v1/articles/" + id + "/visibility").with(as(a.getId())).with(csrf())
                        .contentType(MediaType.APPLICATION_JSON).content("{\"visibility\":\"PRIVATE\"}"))
                .andExpect(status().isNoContent());
        long vp = detail(id, a.getId()).get("version").asLong();
        edit(id, a.getId(), vp, url(a.getId(), "dinner"), null, "00:00:01", "null", c.getId(), d.getId())
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("TAG_NOT_ALLOWED_PRIVATE"));
        edit(id, a.getId(), vp, url(a.getId(), "dinner"), null, "00:00:01", KIMBAP_HEAVEN, c.getId())
                .andExpect(status().isOk());
        assertEquals("ACCEPTED", tagStatus(id, c.getId()));
    }

    /**
     * E2E-09 4단계: 사진을 바꾸면 고른 메뉴와 기록을 지우고 새 사진으로 다시 인식한다.
     * 옛 사진 인식이 바꾼 뒤에 끝나도 새 사진 결과를 덮지 않는다.
     */
    @Test
    void photoChangeRerunsRecognitionAndDropsStaleResult() throws Exception {
        MemberEntity a = member("사진바꿀글쓴이"), b = member("수락친구");
        befriend(a, b);
        String oldUrl = url(a.getId(), "blurry"), newUrl = url(a.getId(), "clear");
        foodOf.put(oldUrl, "01014004");
        foodOf.put(newUrl, "02011027");
        CountDownLatch holdOld = new CountDownLatch(1);
        holds.put(oldUrl, holdOld); // 옛 사진 인식은 바꾸기가 끝날 때까지 붙잡아 둔다

        long id = create(a.getId(), oldUrl, "00:00:01", b.getId());
        tagService.accept(tagId(id, b.getId()), b.getId());
        // 인식이 도는 동안 글쓴이가 메뉴를 직접 골라 두었다
        mvc.perform(put("/api/v1/articles/" + id + "/meal-suggestion").with(as(a.getId())).with(csrf())
                        .contentType(MediaType.APPLICATION_JSON).content("{\"code\":\"04017001\"}"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.status").value("CONFIRMED"));
        // 같이 먹은 메뉴도 골라 두었다(옛 사진 기준)
        mvc.perform(put("/api/v1/articles/" + id + "/meal-suggestion/extras").with(as(a.getId())).with(csrf())
                        .contentType(MediaType.APPLICATION_JSON).content("{\"codes\":[\"10012008\"]}"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.extras.length()").value(1));
        int revisionBefore = jdbc.queryForObject("select revision from meal_suggestion where article_id=?", Integer.class, id);
        assertEquals("04017001", mealCode(id, b.getId()));

        long v = detail(id, a.getId()).get("version").asLong();
        // 남의 업로드 사진으로는 못 바꾼다
        edit(id, a.getId(), v, url(b.getId(), "steal"), "ALBUM", "00:00:01", "null", b.getId())
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("NOT_OWNED_IMAGE"));
        // 사진을 바꿀 때 method 가 없으면 400
        edit(id, a.getId(), v, newUrl, null, "00:00:01", "null", b.getId())
                .andExpect(status().isBadRequest());

        edit(id, a.getId(), v, newUrl, "ALBUM", "00:00:01", "null", b.getId())
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.photoChanged").value(true));

        JsonNode after = detail(id, a.getId());
        assertEquals(newUrl, after.get("imageUrl").asText());
        assertEquals("ALBUM", after.get("method").asText());
        assertEquals(revisionBefore + 1,
                jdbc.queryForObject("select revision from meal_suggestion where article_id=?", Integer.class, id),
                "열려 있던 화면이 옛 revision 으로 메뉴를 저장하지 못한다");
        assertEquals(0, jdbc.queryForObject("select count(*) from meal_extra where article_id=?", Integer.class, id),
                "옛 사진으로 고른 같이 먹은 메뉴도 버린다");

        // 새 사진 인식이 끝나 글쓴이와 수락한 친구 기록이 새 메뉴로 생긴다
        awaitMealCode(id, a.getId(), "02011027");
        awaitMealCode(id, b.getId(), "02011027");
        awaitAnalysis(id, "SUCCEEDED");
        mvc.perform(get("/api/v1/articles/" + id + "/meal-suggestion").with(as(a.getId())))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("PENDING"))
                .andExpect(jsonPath("$.candidates[0].code").value("02011027"));

        // 이제 옛 사진 인식이 끝난다. 새 기록을 바꾸면 안 된다.
        holdOld.countDown();
        Thread.sleep(1_500);
        assertEquals("02011027", mealCode(id, a.getId()));
        assertEquals("02011027", mealCode(id, b.getId()));
        assertEquals("SUCCEEDED", jdbc.queryForObject("select analysis_status from meal_suggestion where article_id=?", String.class, id));
        mvc.perform(get("/api/v1/articles/" + id + "/meal-suggestion").with(as(a.getId())))
                .andExpect(jsonPath("$.candidates[*].code", not(hasItem("01014004"))));
    }

    /** 끼니를 바꾸면 식사 기록 시각도 바뀐다. 올린 시각보다 늦게 잡히지 않는다. 24시간이 지나면 사진·끼니는 못 바꾼다. */
    @Test
    void mealTimeChangeAndEditWindow() throws Exception {
        MemberEntity a = member("끼니글쓴이");
        String photo = url(a.getId(), "brunch");
        long id = create(a.getId(), photo, "00:00:01", new long[0]);
        awaitMealCode(id, a.getId(), "04017001");
        // 올린 시각을 오늘 07:30 으로 둔다(시험 시각과 상관없이 끼니 규칙을 보려고)
        LocalDateTime posted = LocalDateTime.now().withHour(7).withMinute(30).withSecond(0).withNano(0);
        jdbc.update("update article set created_at=?, meal_date=? where id=?",
                Timestamp.valueOf(posted), posted.toLocalDate(), id);
        long v = detail(id, a.getId()).get("version").asLong();

        // 아침(07:00)으로 바꾸면 그 시각, 점심(12:00)이면 올린 시각(07:30)으로 당긴다
        edit(id, a.getId(), v, photo, null, "07:00:00", "null").andExpect(status().isOk());
        var at0700 = tsOf(id, a.getId());
        edit(id, a.getId(), v + 1, photo, null, "12:00:00", "null").andExpect(status().isOk());
        assertEquals(java.time.Duration.ofMinutes(30), java.time.Duration.between(at0700, tsOf(id, a.getId())),
                "12:00 은 올린 시각 07:30 으로 당긴다(07:00 과 30분 차이)");
        assertEquals("12:00:00", detail(id, a.getId()).get("mealTime").asText());

        // 25시간 전 글: 끼니·사진은 400, 식당은 된다
        jdbc.update("update article set created_at=? where id=?", Timestamp.valueOf(LocalDateTime.now().minusHours(25)), id);
        edit(id, a.getId(), v + 2, photo, null, "18:00:00", "null")
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("ARTICLE_EDIT_WINDOW_CLOSED"));
        edit(id, a.getId(), v + 2, url(a.getId(), "other"), "ALBUM", "12:00:00", "null")
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("ARTICLE_EDIT_WINDOW_CLOSED"));
        edit(id, a.getId(), v + 2, photo, null, "12:00:00", KIMBAP_HEAVEN)
                .andExpect(status().isOk());
    }

    /** 인식이 도는 사이 끼니만 고쳐도, 늦게 끝난 인식은 고친 끼니 시각으로 기록한다(작업이 들고 있던 옛 시각이 아니다). */
    @Test
    void inferenceFinishingAfterMealTimeEditUsesNewMealTime() throws Exception {
        MemberEntity a = member("늦은인식글쓴이");
        String photo = url(a.getId(), "slow");
        CountDownLatch hold = new CountDownLatch(1);
        holds.put(photo, hold);
        long id = create(a.getId(), photo, "12:00:00", new long[0]);
        java.time.ZoneId kst = java.time.ZoneId.of("Asia/Seoul");
        LocalDateTime posted = LocalDateTime.now(kst).minusHours(2).withNano(0);
        LocalDateTime target = posted.minusMinutes(30);
        jdbc.update("update article set created_at=?, meal_date=? where id=?",
                Timestamp.valueOf(posted), target.toLocalDate(), id);
        long v = detail(id, a.getId()).get("version").asLong();

        edit(id, a.getId(), v, photo, null,
                target.toLocalTime().format(java.time.format.DateTimeFormatter.ofPattern("HH:mm:ss")), "null")
                .andExpect(status().isOk());
        assertEquals(0, mealLogs(id, a.getId()), "인식이 아직 안 끝났다");
        hold.countDown();
        awaitMealCode(id, a.getId(), "04017001");
        // ts_utc 칸은 UTC 벽시계 값이다. JDBC 가 JVM 시간대로 읽지 않게 글자로 비교한다.
        String stored = jdbc.queryForObject("select date_format(ts_utc, '%Y-%m-%dT%H:%i:%s') from meal_log "
                + "where article_id=? and member_id=?", String.class, id, a.getId());
        // toString()은 초가 0이면 초를 빼고 쓴다("02:35"). DB 글자와 같은 형식으로 맞춘다.
        assertEquals(target.atZone(kst).withZoneSameInstant(ZoneOffset.UTC).toLocalDateTime()
                .format(java.time.format.DateTimeFormatter.ofPattern("yyyy-MM-dd'T'HH:mm:ss")), stored);
    }

    private java.time.Instant tsOf(long articleId, long memberId) {
        return jdbc.queryForObject("select ts_utc from meal_log where article_id=? and member_id=?",
                Timestamp.class, articleId, memberId).toInstant();
    }
}
