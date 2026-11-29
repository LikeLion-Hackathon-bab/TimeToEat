package com.example.timetoeat.qa;

import com.example.timetoeat.domain.member.entity.MemberEntity;
import com.example.timetoeat.domain.participation.adap.out.persistence.ParticipationEntity;
import com.example.timetoeat.domain.participation.adap.out.persistence.ParticipationRepository;
import com.example.timetoeat.global.auth.dto.Oauth2UserInfo;
import com.example.timetoeat.global.auth.model.CustomOauth2User;
import com.example.timetoeat.global.auth.model.Role;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.context.ApplicationContext;
import org.springframework.http.MediaType;
import org.springframework.orm.jpa.support.OpenEntityManagerInViewInterceptor;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.RequestPostProcessor;

import static org.hamcrest.Matchers.hasItem;
import static org.hamcrest.Matchers.hasItems;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.authentication;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * open-in-view 를 끈 뒤에도 연관 회원·음식 이름을 응답에 담는 화면이 그대로 열린다.
 * 요청이 끝날 때까지 DB 연결을 잡지 않으므로, 연관 엔티티는 서비스 트랜잭션 안에서 DTO로 바꿔야 한다.
 * 서비스의 @Transactional(readOnly = true)을 빼면 여기서 LazyInitializationException(500)이 난다.
 */
@AutoConfigureMockMvc
class OpenInViewOffIT extends QaIntegrationSupport {
    @Autowired MockMvc mvc;
    @Autowired ApplicationContext context;
    @Autowired ParticipationRepository participations;

    private RequestPostProcessor as(long memberId) {
        var user = new CustomOauth2User(Oauth2UserInfo.fromJwt(memberId, "qa", "qa@qa.test", Role.ROLE_MEMBER));
        return authentication(new UsernamePasswordAuthenticationToken(user, null, user.getAuthorities()));
    }

    private long article(MemberEntity author) throws Exception {
        mvc.perform(post("/api/v1/articles").with(as(author.getId())).contentType(MediaType.APPLICATION_JSON)
                        .content("{\"imageUrl\":\"https://cdn.example.invalid/qa.jpg\",\"mealTime\":\"12:30:00\",\"method\":\"CAMERA\",\"taggedMemberIds\":[]}"))
                .andExpect(status().is2xxSuccessful());
        return jdbc.queryForObject("select max(id) from article where author_id=?", Long.class, author.getId());
    }

    private long comment(long articleId, MemberEntity who, Long parent) throws Exception {
        String p = parent == null ? "" : "\"parentCommentId\":" + parent + ",";
        mvc.perform(post("/api/v1/articles/" + articleId + "/comments").with(as(who.getId())).contentType(MediaType.APPLICATION_JSON)
                .content("{" + p + "\"content\":\"맛있겠다\"}")).andExpect(status().is2xxSuccessful());
        return jdbc.queryForObject("select max(id) from article_comment where author_id=?", Long.class, who.getId());
    }

    @Test
    void openInViewInterceptorIsNotRegistered() {
        assertTrue(context.getBeansOfType(OpenEntityManagerInViewInterceptor.class).isEmpty(),
                "spring.jpa.open-in-view=false 면 요청 단위 EntityManager 인터셉터가 없다");
    }

    @Test
    void articleDetailAndCommentsCarryAuthorNames() throws Exception {
        var author = member("글쓴이");
        var commenter = member("댓글러");
        var replier = member("답글러");
        befriend(author, commenter); // 글과 댓글은 글쓴이의 친구만
        befriend(author, replier);
        long id = article(author);
        long root = comment(id, commenter, null);
        comment(id, replier, root);

        mvc.perform(get("/api/v1/articles/" + id).with(as(commenter.getId())))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$..authorUsername", hasItem("글쓴이")));
        mvc.perform(get("/api/v1/articles/" + id + "/comments").with(as(commenter.getId())))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$..authorUsername", hasItems("댓글러", "답글러")));
    }

    @Test
    void referralListCarriesUsedByName() throws Exception {
        var inviter = member("추천인");
        var friend = member("가입친구");
        befriend(inviter, friend);

        mvc.perform(get("/api/v1/referrals/me").with(as(inviter.getId())))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data[0].usedByUserName").value("가입친구"));
    }

    @Test
    void preferenceSummaryCarriesFoodLabels() throws Exception {
        long me = member("취향").getId();
        mvc.perform(post("/api/v1/onboarding").with(as(me)).contentType(MediaType.APPLICATION_JSON)
                        .content("{\"userName\":\"취향\",\"likedCodes\":[\"90010001\"],\"allergyCodes\":[\"90020005\"]}"))
                .andExpect(status().isNoContent());

        mvc.perform(get("/api/v1/preferences/me").with(as(me)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.likes[0].code").value("90010001"))
                .andExpect(jsonPath("$.likes[0].label").isNotEmpty())
                .andExpect(jsonPath("$.allergies[0].label").isNotEmpty());
    }

    @Test
    void postDetailCarriesOwnerAndParticipantNames() throws Exception {
        var owner = member("모집자");
        var joiner = member("참여자");
        var p = openPost(owner, 3);
        participations.save(new ParticipationEntity(p, joiner));

        mvc.perform(get("/api/v1/posts/" + p.getId()).with(as(joiner.getId())))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.author.name").value("모집자"))
                .andExpect(jsonPath("$.data.participants[0].name").value("참여자"));
    }
}
