package com.example.timetoeat.qa;

import com.example.timetoeat.domain.member.entity.MemberEntity;
import com.example.timetoeat.domain.member.entity.RefreshToken;
import com.example.timetoeat.domain.member.repository.RefreshTokenRepository;
import com.example.timetoeat.global.auth.jwt.JwtProvider;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import jakarta.servlet.http.Cookie;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.core.io.FileSystemResource;
import org.springframework.jdbc.datasource.init.ResourceDatabasePopulator;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;

import javax.sql.DataSource;
import java.nio.charset.StandardCharsets;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.*;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

/**
 * 내 정보 내려받기(#359): 재인증, 요청 재사용, 하루 횟수, 본인 확인, 만료, 파일 내용(남의 개인정보 없음), 접근 기록.
 * 실제 MySQL 에서 돈다(QA_IT=1).
 */
@AutoConfigureMockMvc
class DataExportIT extends QaIntegrationSupport {
    private static final String BASE = "/api/v1/members/me/data-export";

    @Autowired MockMvc mvc;
    @Autowired JwtProvider jwt;
    @Autowired RefreshTokenRepository sessions;
    @Autowired ObjectMapper objectMapper;
    @Autowired DataSource dataSource;

    record Login(String access, String refresh) {}

    /** 실제 로그인처럼 access·refresh 토큰과 기기 행을 만든다. minutesAgo 는 그 기기의 로그인 시각. */
    private Login login(MemberEntity m, int minutesAgo) {
        var tokens = jwt.issueToken(m, new Date());
        sessions.save(RefreshToken.create(m.getId(), tokens.getRefreshToken(), new Date(System.currentTimeMillis() + 3_600_000)));
        jdbc.update("update refresh_token set created_at = ? where token_hash = sha2(?, 256)",
                LocalDateTime.now().minusMinutes(minutesAgo), tokens.getRefreshToken());
        return new Login(tokens.getAccessToken(), tokens.getRefreshToken());
    }

    private ResultActions requestExport(Login l) throws Exception {
        return mvc.perform(post(BASE).header("Authorization", "Bearer " + l.access())
                .cookie(new Cookie("refreshToken", l.refresh())));
    }

    private ResultActions requestExport(String access, String refresh) throws Exception {
        var req = post(BASE).header("Authorization", "Bearer " + access);
        if (refresh != null) req.cookie(new Cookie("refreshToken", refresh));
        return mvc.perform(req);
    }

    private long createdId(Login l) throws Exception {
        String body = requestExport(l).andExpect(status().isAccepted()).andReturn().getResponse().getContentAsString();
        return objectMapper.readTree(body).path("data").path("id").asLong();
    }

    private int count(String sql, Object... args) {
        return jdbc.queryForObject(sql, Integer.class, args);
    }

    @Test
    void withoutLoginIs401() throws Exception {
        mvc.perform(get(BASE)).andExpect(status().isUnauthorized());
        mvc.perform(post(BASE)).andExpect(status().isUnauthorized());
        mvc.perform(get(BASE + "/1")).andExpect(status().isUnauthorized());
        mvc.perform(get(BASE + "/1/download")).andExpect(status().isUnauthorized());
    }

    @Test
    void oldLoginMustReauthenticate() throws Exception {
        var a = member("오래된기기");
        var old = login(a, 30);
        mvc.perform(get(BASE).header("Authorization", "Bearer " + old.access())
                        .cookie(new Cookie("refreshToken", old.refresh())))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.reauthRequired").value(true))
                .andExpect(jsonPath("$.data.latest").value(org.hamcrest.Matchers.nullValue()));
        requestExport(old).andExpect(status().isForbidden()).andExpect(jsonPath("$.code").value("REAUTH_REQUIRED"));
        // 쿠키 없음
        requestExport(old.access(), null).andExpect(status().isForbidden()).andExpect(jsonPath("$.code").value("REAUTH_REQUIRED"));
        // 폐기된 기기 행
        var revoked = login(a, 1);
        jdbc.update("update refresh_token set revoked = true where token_hash = sha2(?, 256)", revoked.refresh());
        requestExport(revoked).andExpect(status().isForbidden());
        // 만료된 기기 행
        var expired = login(a, 1);
        jdbc.update("update refresh_token set expired_at = ? where token_hash = sha2(?, 256)", LocalDateTime.now().minusMinutes(1), expired.refresh());
        requestExport(expired).andExpect(status().isForbidden());
        // 남의 기기 쿠키(방금 로그인한 b)로는 a 가 요청할 수 없다
        var b = member("남의기기");
        var bl = login(b, 1);
        requestExport(old.access(), bl.refresh()).andExpect(status().isForbidden());
        assertThat(count("select count(*) from data_export_request where member_id=?", a.getId())).isZero();
    }

    @Test
    void recentLoginGets202AndActiveRequestIsReused() throws Exception {
        var a = member("새로그인");
        var l = login(a, 2);
        mvc.perform(get(BASE).header("Authorization", "Bearer " + l.access()).cookie(new Cookie("refreshToken", l.refresh())))
                .andExpect(jsonPath("$.data.reauthRequired").value(false));
        long id = createdId(l);
        requestExport(l).andExpect(status().isAccepted())
                .andExpect(jsonPath("$.data.id").value(id))
                .andExpect(jsonPath("$.data.status").value("READY"))
                .andExpect(jsonPath("$.data.downloadCount").value(0))
                .andExpect(jsonPath("$.data.expiresAt").exists());
        assertThat(count("select count(*) from data_export_request where member_id=?", a.getId())).isEqualTo(1);
        mvc.perform(get(BASE).header("Authorization", "Bearer " + l.access()))
                .andExpect(jsonPath("$.data.reauthRequired").value(true)) // 쿠키 없는 요청
                .andExpect(jsonPath("$.data.latest.id").value(id));
        mvc.perform(get(BASE + "/" + id).header("Authorization", "Bearer " + l.access()))
                .andExpect(status().isOk()).andExpect(jsonPath("$.data.status").value("READY"));
        var expires = jdbc.queryForObject("select timestampdiff(minute, requested_at, expires_at) from data_export_request where id=?",
                Long.class, id);
        assertThat(expires).isEqualTo(24 * 60);
    }

    @Test
    void previousTokenWithinRotationGraceCountsAsSameDevice() throws Exception {
        var a = member("회전유예");
        var l = login(a, 3);
        Long rowId = jdbc.queryForObject("select id from refresh_token where token_hash = sha2(?, 256)", Long.class, l.refresh());
        // 갱신 응답이 브라우저에 닿지 못해 쿠키에 이전 토큰이 남은 경우
        jdbc.update("update refresh_token set token = ? where id = ?", "rotated-" + UUID.randomUUID(), rowId);
        requestExport(l).andExpect(status().isForbidden());
        // 회전이 남기는 유예 기록(바로 앞 토큰과 유예 만료 시각)
        jdbc.update("update refresh_token set previous_token = ?, previous_valid_until = ? where id = ?",
                l.refresh(), LocalDateTime.now().plusSeconds(30), rowId);
        requestExport(l).andExpect(status().isAccepted());
    }

    @Test
    void moreThanThreeNewRequestsADayIs429() throws Exception {
        var a = member("하루세번");
        var l = login(a, 1);
        LocalDateTime now = LocalDateTime.now(ZoneId.of("Asia/Seoul"));
        LocalDateTime earlier = now.minusSeconds(5).isBefore(now.toLocalDate().atStartOfDay()) ? now : now.minusSeconds(5);
        for (int i = 0; i < 3; i++) {
            // 오늘 만든 요청(이미 만료 처리됨)
            jdbc.update("insert into data_export_request (member_id, status, requested_at, expires_at, download_count, created_at, updated_at) "
                    + "values (?, 'EXPIRED', ?, ?, 0, now(6), now(6))", a.getId(), earlier, earlier);
        }
        requestExport(l).andExpect(status().isTooManyRequests()).andExpect(jsonPath("$.code").value("EXPORT_DAILY_LIMIT"));
        // 어제 요청은 세지 않는다
        jdbc.update("update data_export_request set requested_at = ? where member_id = ?", now.minusDays(1), a.getId());
        requestExport(l).andExpect(status().isAccepted());
    }

    @Test
    void othersRequestIs404() throws Exception {
        var a = member("주인");
        var b = member("남");
        long id = createdId(login(a, 1));
        var bl = login(b, 1);
        mvc.perform(get(BASE + "/" + id).header("Authorization", "Bearer " + bl.access()))
                .andExpect(status().isNotFound()).andExpect(jsonPath("$.code").value("EXPORT_NOT_FOUND"));
        mvc.perform(get(BASE + "/" + id + "/download").header("Authorization", "Bearer " + bl.access()))
                .andExpect(status().isNotFound()).andExpect(jsonPath("$.code").value("EXPORT_NOT_FOUND"));
        mvc.perform(get(BASE + "/999999999/download").header("Authorization", "Bearer " + bl.access()))
                .andExpect(status().isNotFound());
        assertThat(count("select download_count from data_export_request where id=?", id)).isZero();
    }

    @Test
    void expiredRequestIs410AndNewOneCanBeMade() throws Exception {
        var a = member("만료");
        var l = login(a, 1);
        long id = createdId(l);
        jdbc.update("update data_export_request set expires_at = ? where id = ?", LocalDateTime.now().minusSeconds(1), id);
        mvc.perform(get(BASE + "/" + id).header("Authorization", "Bearer " + l.access()))
                .andExpect(status().isOk()).andExpect(jsonPath("$.data.status").value("EXPIRED"));
        mvc.perform(get(BASE + "/" + id + "/download").header("Authorization", "Bearer " + l.access()))
                .andExpect(status().isGone()).andExpect(jsonPath("$.code").value("EXPORT_EXPIRED"));
        assertThat(jdbc.queryForObject("select status from data_export_request where id=?", String.class, id)).isEqualTo("EXPIRED");
        assertThat(count("select download_count from data_export_request where id=?", id)).isZero();
        // 만료 뒤에는 새 요청이 만들어진다
        long next = createdId(l);
        assertThat(next).isNotEqualTo(id);
    }

    @Test
    void fileHasMyDataButNoOtherMembersPersonalData() throws Exception {
        var a = member("내보내는나");
        var b = member("친구비");
        var c = member("태그한사람");
        befriend(a, b);
        befriend(c, a);
        jdbc.update("update member set bio = '점심 좋아' where id = ?", a.getId());
        jdbc.update("update member set profile_image_url = 'https://img.test/b-secret-face.jpg' where id = ?", b.getId());
        jdbc.update("update member set profile_image_url = 'https://img.test/c-secret-face.jpg' where id = ?", c.getId());
        // 취향·알레르기
        jdbc.update("insert ignore into food_code (code, label) values ('QA_EXP_LIKE', '김치찌개'), ('QA_EXP_ALG', '비밀알레르기식품')");
        jdbc.update("insert into member_food_preference (member_id, food_code, type) values (?, 'QA_EXP_LIKE', 'LIKE')", a.getId());
        jdbc.update("insert into member_food_preference (member_id, food_code, type) values (?, 'QA_EXP_ALG', 'ALLERGY')", b.getId());
        jdbc.update("insert into member_food_preference (member_id, food_code, type) values (?, 'QA_EXP_ALG', 'ALLERGY')", c.getId());
        jdbc.update("insert into member_custom_allergy (member_id, label, sort_order) values (?, '내땅콩', 0)", a.getId());
        jdbc.update("insert into member_custom_allergy (member_id, label, sort_order) values (?, '친구만의복숭아', 0)", b.getId());
        // 내 글(b 를 태그), 내 댓글, c 가 나를 태그한 글
        long myArticle = article(a, "https://img.test/my-meal.jpg", "내단골식당");
        jdbc.update("insert into article_tag (tagged_member_id, article_id) values (?, ?)", b.getId(), myArticle);
        jdbc.update("insert into meal_log (article_id, member_id, code, label, confidence, ts_utc, created_at, updated_at) "
                + "values (?, ?, 'QA_EXP_LIKE', '김치찌개', 0.9, now(6), now(6), now(6))", myArticle, a.getId());
        long cArticle = article(c, "https://img.test/c-secret-meal.jpg", "남의식당");
        jdbc.update("insert into article_tag (tagged_member_id, article_id) values (?, ?)", a.getId(), cArticle);
        jdbc.update("insert into article_comment (author_id, article_id, content, created_at, updated_at) values (?, ?, ?, now(6), now(6))",
                a.getId(), cArticle, "내가 남긴 댓글이에요");
        jdbc.update("insert into article_comment (author_id, article_id, content, created_at, updated_at) values (?, ?, ?, now(6), now(6))",
                c.getId(), myArticle, "남이 남긴 댓글");
        // 초대(상대는 닉네임만)
        jdbc.update("insert into invitation (inviter_id, invitee_id, message, status, created_at) values (?, ?, '밥 먹자', 'PENDING', now())",
                b.getId(), a.getId());
        // 내 공고
        openPost(a, 3);

        var l = login(a, 1);
        long id = createdId(l);
        var res = mvc.perform(get(BASE + "/" + id + "/download").header("Authorization", "Bearer " + l.access()))
                .andExpect(status().isOk())
                .andExpect(header().string("Cache-Control", org.hamcrest.Matchers.containsString("no-store")))
                .andExpect(header().string("Content-Disposition", org.hamcrest.Matchers.startsWith("attachment;")))
                .andExpect(header().string("Content-Disposition", org.hamcrest.Matchers.containsString(
                        "babmukdang-my-data-" + LocalDate.now(ZoneId.of("Asia/Seoul")).format(DateTimeFormatter.BASIC_ISO_DATE) + ".json")))
                .andExpect(content().contentTypeCompatibleWith("application/json"))
                .andReturn().getResponse();
        String text = new String(res.getContentAsByteArray(), StandardCharsets.UTF_8);
        JsonNode file = objectMapper.readTree(text);

        assertThat(file.path("member").path("email").asText()).isEqualTo(a.getEmail());
        assertThat(file.path("member").path("intro").asText()).isEqualTo("점심 좋아");
        assertThat(file.path("preferences").path("likes").get(0).path("label").asText()).isEqualTo("김치찌개");
        assertThat(file.path("preferences").path("allergies").size()).isZero();
        assertThat(file.path("preferences").path("customAllergies").get(0).asText()).isEqualTo("내땅콩");
        JsonNode art = file.path("articles").get(0);
        assertThat(art.path("id").asLong()).isEqualTo(myArticle);
        assertThat(art.path("imageUrl").asText()).isEqualTo("https://img.test/my-meal.jpg");
        assertThat(art.path("restaurant").path("name").asText()).isEqualTo("내단골식당");
        assertThat(art.path("meals").get(0).asText()).isEqualTo("김치찌개");
        assertThat(art.path("taggedNicknames").get(0).asText()).isEqualTo(b.getUsername());
        assertThat(file.path("comments").size()).isEqualTo(1);
        assertThat(file.path("comments").get(0).path("content").asText()).isEqualTo("내가 남긴 댓글이에요");
        assertThat(file.path("taggedIn").get(0).path("articleId").asLong()).isEqualTo(cArticle);
        assertThat(file.path("taggedIn").get(0).path("authorNickname").asText()).isEqualTo(c.getUsername());
        assertThat(file.path("invitations").get(0).path("direction").asText()).isEqualTo("RECEIVED");
        assertThat(file.path("invitations").get(0).path("counterpartNickname").asText()).isEqualTo(b.getUsername());
        assertThat(file.path("posts").size()).isEqualTo(1);
        List<String> friendNames = new ArrayList<>();
        file.path("friends").forEach(f -> friendNames.add(f.path("nickname").asText()));
        assertThat(friendNames).containsExactlyInAnyOrder(b.getUsername(), c.getUsername());
        file.path("friends").forEach(f -> assertThat(f.size()).isEqualTo(1)); // 닉네임만

        // 다른 회원의 메일·알레르기·사진 주소는 없다
        assertThat(text).doesNotContain(b.getEmail(), c.getEmail(), "비밀알레르기식품", "친구만의복숭아",
                "b-secret-face", "c-secret-face", "c-secret-meal", "남이 남긴 댓글");

        // 접근 기록
        mvc.perform(get(BASE + "/" + id + "/download").header("Authorization", "Bearer " + l.access())).andExpect(status().isOk());
        assertThat(count("select download_count from data_export_request where id=?", id)).isEqualTo(2);
        assertThat(jdbc.queryForObject("select last_downloaded_at is not null from data_export_request where id=?", Boolean.class, id)).isTrue();
        mvc.perform(get(BASE + "/" + id).header("Authorization", "Bearer " + l.access()))
                .andExpect(jsonPath("$.data.downloadCount").value(2));
    }

    /** 다른 기능이 만드는 표가 있으면 넣고, 없으면 키를 뺀다. */
    @Test
    void optionalTablesAreIncludedOnlyWhenPresent() throws Exception {
        var a = member("선택표");
        var l = login(a, 1);
        long id = createdId(l);
        List<String> created = new ArrayList<>();
        try {
            JsonNode before = download(l, id);
            for (String t : List.of("notification_setting", "menu_recommendation", "inquiry")) {
                if (!tableExists(t)) assertThat(before.has(t.equals("notification_setting") ? "notificationSettings"
                        : t.equals("inquiry") ? "inquiries" : "recommendations")).isFalse();
            }
            createIfAbsent(created, "notification_setting", "CREATE TABLE notification_setting (member_id BIGINT NOT NULL, "
                    + "push_enabled BIT(1) NOT NULL, activity_enabled BIT(1) NOT NULL, meal_enabled BIT(1) NOT NULL, "
                    + "benefit_enabled BIT(1) NOT NULL, news_enabled BIT(1) NOT NULL, quiet_enabled BIT(1) NOT NULL, "
                    + "quiet_start TIME(6) NOT NULL, quiet_end TIME(6) NOT NULL, created_at DATETIME(6) NOT NULL, "
                    + "updated_at DATETIME(6) NOT NULL, PRIMARY KEY (member_id))");
            createIfAbsent(created, "menu_recommendation", "CREATE TABLE menu_recommendation (id BIGINT NOT NULL AUTO_INCREMENT, "
                    + "member_id BIGINT NOT NULL, request_hash VARCHAR(64) NOT NULL, recent_mode VARCHAR(16) NOT NULL, "
                    + "items_json TEXT NOT NULL, excluded_codes_json TEXT NOT NULL, selected_code VARCHAR(16) NULL, "
                    + "selected_label VARCHAR(100) NULL, selected_at DATETIME(6) NULL, created_at DATETIME(6) NOT NULL, "
                    + "updated_at DATETIME(6) NOT NULL, PRIMARY KEY (id))");
            createIfAbsent(created, "menu_recommendation_feedback", "CREATE TABLE menu_recommendation_feedback ("
                    + "id BIGINT NOT NULL AUTO_INCREMENT, recommendation_id BIGINT NOT NULL, member_id BIGINT NOT NULL, "
                    + "type VARCHAR(24) NOT NULL, code VARCHAR(16) NOT NULL DEFAULT '', label VARCHAR(100) NULL, "
                    + "created_at DATETIME(6) NOT NULL, updated_at DATETIME(6) NOT NULL, PRIMARY KEY (id))");
            createIfAbsent(created, "inquiry", "CREATE TABLE inquiry (id BIGINT NOT NULL AUTO_INCREMENT, member_id BIGINT NOT NULL, "
                    + "category VARCHAR(16) NOT NULL, title VARCHAR(60) NOT NULL, content VARCHAR(2000) NOT NULL, "
                    + "reply_email VARCHAR(254) NULL, app_version VARCHAR(32) NULL, status VARCHAR(16) NOT NULL, answer TEXT NULL, "
                    + "answered_at DATETIME(6) NULL, idempotency_key VARCHAR(64) NULL, created_at DATETIME(6) NOT NULL, "
                    + "updated_at DATETIME(6) NOT NULL, PRIMARY KEY (id))");

            // 열 이름을 적는다: 표가 엔티티로 만들어지면(ddl-auto=create) 열 순서가 SQL 파일과 다르다
            jdbc.update("insert into notification_setting (member_id, push_enabled, activity_enabled, meal_enabled, benefit_enabled, "
                    + "news_enabled, quiet_enabled, quiet_start, quiet_end, created_at, updated_at) "
                    + "values (?, 1, 1, 0, 1, 0, 1, '22:00:00', '08:00:00', now(6), now(6))", a.getId());
            jdbc.update("insert into menu_recommendation (member_id, request_hash, recent_mode, items_json, excluded_codes_json, "
                    + "selected_code, selected_label, selected_at, created_at, updated_at) values (?, 'h', 'EXCLUDE', "
                    + "'[{\"code\":\"A1\",\"label\":\"비빔밥\",\"score\":0.9,\"reasons\":[],\"rank\":1}]', '[]', 'A1', '비빔밥', now(6), now(6), now(6))",
                    a.getId());
            Long recoId = jdbc.queryForObject("select max(id) from menu_recommendation where member_id=?", Long.class, a.getId());
            jdbc.update("insert into menu_recommendation_feedback (recommendation_id, member_id, type, code, label, created_at, updated_at) "
                    + "values (?, ?, 'GOOD', '', null, now(6), now(6))", recoId, a.getId());
            jdbc.update("insert into inquiry (member_id, category, title, content, reply_email, status, created_at, updated_at) "
                    + "values (?, 'BUG', '버그 제보', '사진이 안 올라가요 도와주세요', 'me@qa.test', 'RECEIVED', now(6), now(6))", a.getId());

            JsonNode after = download(l, id);
            assertThat(after.path("notificationSettings").path("mealEnabled").asBoolean()).isFalse();
            assertThat(after.path("notificationSettings").path("pushEnabled").asBoolean()).isTrue();
            JsonNode reco = after.path("recommendations").get(0);
            assertThat(reco.path("items").get(0).path("label").asText()).isEqualTo("비빔밥");
            assertThat(reco.path("selected").path("code").asText()).isEqualTo("A1");
            assertThat(reco.path("feedback").get(0).path("type").asText()).isEqualTo("GOOD");
            assertThat(after.path("inquiries").get(0).path("title").asText()).isEqualTo("버그 제보");
        } finally {
            for (String t : created) jdbc.execute("DROP TABLE " + t);
        }
    }

    /** db/data_export_request.sql 은 Hibernate 가 만든 표와 같아야 한다(운영은 ddl-auto=validate). 두 번 실행해도 된다. */
    @Test
    void sqlFileMatchesEntity() {
        var hibernate = columns();
        jdbc.execute("drop table data_export_request");
        var sql = new ResourceDatabasePopulator(new FileSystemResource("db/data_export_request.sql"));
        sql.execute(dataSource);
        sql.execute(dataSource);
        assertThat(columns()).isEqualTo(hibernate);
        assertThat(jdbc.queryForList("select column_name from information_schema.statistics where table_schema = database() "
                + "and table_name = 'data_export_request' and index_name = 'idx_data_export_request_member_created' order by seq_in_index",
                String.class)).containsExactly("member_id", "created_at");
    }

    private List<Map<String, Object>> columns() {
        return jdbc.queryForList("select column_name, column_type, is_nullable, column_key, column_default, extra from information_schema.columns "
                + "where table_schema = database() and table_name = 'data_export_request' order by column_name");
    }

    private JsonNode download(Login l, long id) throws Exception {
        byte[] body = mvc.perform(get(BASE + "/" + id + "/download").header("Authorization", "Bearer " + l.access()))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsByteArray();
        return objectMapper.readTree(body);
    }

    private boolean tableExists(String t) {
        return count("select count(*) from information_schema.tables where table_schema = database() and table_name = ?", t) > 0;
    }

    private void createIfAbsent(List<String> created, String table, String ddl) {
        if (tableExists(table)) return;
        jdbc.execute(ddl);
        created.add(table);
    }

    private long article(MemberEntity author, String imageUrl, String placeName) {
        jdbc.update("insert into article (author_id, image_url, meal_date, meal_time, place_id, restaurant_label, like_count, comment_count, "
                        + "version, created_at, updated_at) values (?, ?, ?, '12:30:00', '777', ?, 0, 0, 0, now(6), now(6))",
                author.getId(), imageUrl, LocalDate.now(), placeName);
        return jdbc.queryForObject("select max(id) from article where author_id=?", Long.class, author.getId());
    }
}
