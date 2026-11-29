package com.example.timetoeat.qa;

import com.example.timetoeat.global.auth.dto.Oauth2UserInfo;
import com.example.timetoeat.global.auth.model.CustomOauth2User;
import com.example.timetoeat.global.auth.model.Role;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.test.web.servlet.request.RequestPostProcessor;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.authentication;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.options;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * 글 작성 요청에 Idempotency-Key(헤더 또는 본문 idempotencyKey)가 있으면 같은 글쓴이의 같은 키로는 글이 한 번만 생긴다.
 * 응답을 못 받은 앱이 다시 보내도, 같은 요청이 동시에 와도 1건이다. 키가 없으면 예전처럼 요청마다 글이 생긴다.
 */
@AutoConfigureMockMvc
class ArticleIdempotencyKeyIT extends QaIntegrationSupport {
    @Autowired MockMvc mvc;

    private RequestPostProcessor as(long memberId) {
        var user = new CustomOauth2User(Oauth2UserInfo.fromJwt(memberId, "qa", "qa@qa.test", Role.ROLE_MEMBER));
        return authentication(new UsernamePasswordAuthenticationToken(user, null, user.getAuthorities()));
    }

    private static String body(String extra) {
        return "{\"imageUrl\":\"https://cdn.example.invalid/a.png\",\"mealTime\":\"12:00:00\",\"method\":\"ALBUM\"" + extra + "}";
    }

    private MockHttpServletRequestBuilder create(long me, String headerKey, String bodyKey) {
        var req = post("/api/v1/articles").with(as(me)).contentType(MediaType.APPLICATION_JSON)
                .content(body(bodyKey == null ? "" : ",\"idempotencyKey\":\"" + bodyKey + "\""));
        return headerKey == null ? req : req.header("Idempotency-Key", headerKey);
    }

    private long created(MockHttpServletRequestBuilder req) throws Exception {
        String location = mvc.perform(req).andExpect(status().isCreated()).andReturn().getResponse().getHeader("Location");
        return Long.parseLong(location.substring(location.lastIndexOf('/') + 1));
    }

    private int articlesOf(long me) {
        return jdbc.queryForObject("select count(*) from article where author_id=?", Integer.class, me);
    }

    private static String key() {
        return UUID.randomUUID().toString();
    }

    @Test
    void sameKeyCreatesOneArticleAndReturnsTheSameLocation() throws Exception {
        long me = member("다시보냄").getId();
        String key = key();

        long first = created(create(me, key, null));
        long again = created(create(me, key, null));
        // 본문 값으로 보내도 같은 키로 본다
        long viaBody = created(create(me, null, key));

        assertEquals(first, again);
        assertEquals(first, viaBody);
        assertEquals(1, articlesOf(me));
    }

    @Test
    void keysAreScopedToTheAuthorAndOptional() throws Exception {
        long a = member("가").getId();
        long b = member("나").getId();
        String key = key();

        long ofA = created(create(a, key, null));
        long ofB = created(create(b, key, null));
        assertNotEquals(ofA, ofB, "다른 회원이 같은 키를 써도 서로의 글을 돌려받지 않는다");

        // 다른 키, 키 없음은 요청마다 새 글
        created(create(a, key(), null));
        created(create(a, null, null));
        created(create(a, null, null));
        assertEquals(4, articlesOf(a));
        assertEquals(1, articlesOf(b));
    }

    @Test
    void concurrentRequestsWithTheSameKeyCreateOneArticle() throws Exception {
        long me = member("동시").getId();
        String key = key();
        int n = 6;
        var start = new CyclicBarrier(n);
        var pool = Executors.newFixedThreadPool(n);
        try {
            Callable<Long> call = () -> {
                start.await(10, TimeUnit.SECONDS);
                return created(create(me, key, null));
            };
            List<Future<Long>> results = pool.invokeAll(java.util.Collections.nCopies(n, call), 60, TimeUnit.SECONDS);
            long first = results.get(0).get();
            for (Future<Long> r : results) assertEquals(first, r.get(), "모든 응답이 같은 글을 가리킨다");
        } finally {
            pool.shutdownNow();
        }
        assertEquals(1, articlesOf(me));
    }

    @Test
    void malformedKeyIsRejected() throws Exception {
        long me = member("형식").getId();
        mvc.perform(create(me, "short", null)).andExpect(status().isBadRequest());
        mvc.perform(create(me, "has space in the key", null)).andExpect(status().isBadRequest());
        mvc.perform(create(me, "k".repeat(65), null)).andExpect(status().isBadRequest());
        mvc.perform(create(me, null, "bad key!")).andExpect(status().isBadRequest());
        assertEquals(0, articlesOf(me));
    }

    /** 브라우저가 헤더를 보낼 수 있게 CORS 사전 요청에서 허용한다. */
    @Test
    void corsPreflightAllowsTheHeader() throws Exception {
        mvc.perform(options("/api/v1/articles")
                        .header("Origin", "https://bab-muk-dang-client.vercel.app")
                        .header("Access-Control-Request-Method", "POST")
                        .header("Access-Control-Request-Headers", "authorization,content-type,idempotency-key"))
                .andExpect(status().isOk());
    }

    /**
     * 운영(ddl-auto=validate)용 db/article_idempotency_key.sql 이 엔티티가 만드는 열·유일 키와 같은 모양이고 다시 실행해도 된다.
     * 시험 DB 는 엔티티로 만들어져 이미 열이 있으므로, 먼저 지운 뒤 스크립트를 두 번 돌린다(첫 번은 ALTER, 두 번째는 건너뜀).
     * 세션 변수(@has_col 등)를 쓰므로 한 연결에서 실행한다.
     */
    @Test
    void migrationMatchesTheEntityAndIsRerunnable() throws Exception {
        String colQuery = "select data_type, character_maximum_length len, is_nullable from information_schema.columns"
                + " where table_schema = database() and table_name = 'article' and column_name = 'idempotency_key'";
        String ukQuery = "select group_concat(column_name order by seq_in_index) from information_schema.statistics"
                + " where table_schema = database() and table_name = 'article' and index_name = 'uk_article_author_idempotency_key' and non_unique = 0";
        var entityCol = jdbc.queryForMap(colQuery);
        assertEquals("author_id,idempotency_key", jdbc.queryForObject(ukQuery, String.class));

        // 엔티티가 만든 열과 키를 지운다. 유일 키가 author_id 외래 키의 인덱스로 쓰이고 있을 수 있어 일반 인덱스를 먼저 둔다.
        jdbc.execute("create index idx_tmp_article_author on article (author_id)");
        jdbc.execute("alter table article drop index uk_article_author_idempotency_key");
        jdbc.execute("alter table article drop column idempotency_key");
        assertEquals(0, jdbc.queryForList(colQuery).size());
        assertNull(jdbc.queryForObject(ukQuery, String.class));

        String sql = Files.readString(Path.of("db/article_idempotency_key.sql"));
        List<String> statements = java.util.Arrays.stream(sql.replaceAll("(?m)^--.*$", "").split(";"))
                .map(String::trim).filter(st -> !st.isEmpty()).toList();
        for (int run = 0; run < 2; run++) {
            jdbc.execute((org.springframework.jdbc.core.ConnectionCallback<Void>) con -> {
                try (var st = con.createStatement()) {
                    for (String stmt : statements) st.execute(stmt);
                }
                return null;
            });
            assertEquals(entityCol, jdbc.queryForMap(colQuery), "열 모양이 엔티티와 같다 (실행 " + (run + 1) + ")");
            assertEquals("author_id,idempotency_key", jdbc.queryForObject(ukQuery, String.class), "유일 키 (실행 " + (run + 1) + ")");
        }
        jdbc.execute("alter table article drop index idx_tmp_article_author");
    }
}
