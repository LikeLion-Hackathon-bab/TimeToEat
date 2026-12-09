package com.example.timetoeat.qa;

import com.example.timetoeat.domain.article.entity.Article;
import com.example.timetoeat.domain.article.repository.ArticleRepository;
import com.example.timetoeat.domain.member.entity.MemberEntity;
import com.example.timetoeat.global.auth.dto.Oauth2UserInfo;
import com.example.timetoeat.global.auth.model.CustomOauth2User;
import com.example.timetoeat.global.auth.model.Role;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.MediaType;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.request.RequestPostProcessor;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.authentication;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * 화면에 안 보이는 댓글(숨긴 댓글, 그 아래 답글, 지운 댓글) 신고는 없는 댓글과 같은 404 다.
 * 예전에는 숨긴 댓글·자리만 남은 지운 댓글이 201(다시 신고하면 409)이라 숨김 여부가 신고 응답으로 드러났다.
 */
class HiddenCommentReportIT extends QaIntegrationSupport {
    @Autowired MockMvc mvc;
    @Autowired ArticleRepository articles;

    private RequestPostProcessor as(MemberEntity m) {
        var user = new CustomOauth2User(Oauth2UserInfo.fromJwt(m.getId(), m.getUsername(), m.getEmail(), Role.ROLE_MEMBER));
        return authentication(new UsernamePasswordAuthenticationToken(user, null, user.getAuthorities()));
    }

    private long comment(MemberEntity author, long articleId, Long parentId) throws Exception {
        String body = parentId == null ? "{\"content\":\"맛있겠다\"}" : "{\"content\":\"답글\",\"parentCommentId\":" + parentId + "}";
        mvc.perform(post("/api/v1/articles/" + articleId + "/comments").with(as(author))
                .contentType(MediaType.APPLICATION_JSON).content(body)).andExpect(status().is2xxSuccessful());
        return jdbc.queryForObject("select max(id) from article_comment where author_id=?", Long.class, author.getId());
    }

    private ResultActions report(MemberEntity reporter, long commentId) throws Exception {
        return mvc.perform(post("/api/v1/reports").with(as(reporter)).contentType(MediaType.APPLICATION_JSON)
                .content("{\"targetType\":\"COMMENT\",\"targetId\":" + commentId + ",\"reason\":\"ABUSE\"}"));
    }

    private void notFound(MemberEntity reporter, long commentId) throws Exception {
        report(reporter, commentId).andExpect(status().isNotFound()).andExpect(jsonPath("$.code").value("REPORT_TARGET_NOT_FOUND"));
    }

    @Test
    void invisibleCommentsAnswerLikeMissingOnes() throws Exception {
        var author = member("글쓴이");
        var b = member("댓글이");
        var c = member("신고자");
        befriend(author, b);
        befriend(c, author);
        long art = articles.save(Article.builder().author(author).imageUrl("https://cdn.example.invalid/" + UUID.randomUUID() + ".png")
                .mealDate(LocalDate.now()).mealTime(LocalTime.NOON).build()).getId();

        long hidden = comment(b, art, null);
        long replyUnderHidden = comment(author, art, hidden);
        long deepReply = comment(b, art, replyUnderHidden);
        long withReply = comment(b, art, null);
        comment(author, art, withReply);
        long plain = comment(b, art, null);

        jdbc.update("update article_comment set hidden_at = ? where id = ?", LocalDateTime.now(), hidden);
        mvc.perform(delete("/api/v1/articles/comments/" + withReply).with(as(b))).andExpect(status().is2xxSuccessful());
        assertEquals(1, jdbc.queryForObject("select count(*) from article_comment where id = ? and deleted_at is not null",
                Integer.class, withReply), "답글이 있어 자리만 남은 지운 댓글");

        notFound(c, 999_999_999L);           // 없는 댓글
        notFound(c, hidden);                 // 관리자가 숨긴 댓글
        notFound(c, replyUnderHidden);       // 숨긴 댓글의 답글
        notFound(c, deepReply);              // 그 아래 답글
        notFound(c, withReply);              // 자리만 남은 지운 댓글
        notFound(b, hidden);                 // 쓴 사람도 자기 신고(400) 전에 404
        assertEquals(0, jdbc.queryForObject("select count(*) from report where reporter_id = ?", Integer.class, c.getId()));

        report(c, plain).andExpect(status().isCreated());
        report(c, plain).andExpect(status().isConflict());

        // 숨김을 풀면 다시 신고할 수 있다
        jdbc.update("update article_comment set hidden_at = null where id = ?", hidden);
        report(c, replyUnderHidden).andExpect(status().isCreated());
    }
}
