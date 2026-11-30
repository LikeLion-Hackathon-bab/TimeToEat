package com.example.timetoeat.qa;

import com.example.timetoeat.domain.article.entity.Article;
import com.example.timetoeat.domain.article.entity.ArticleTag;
import com.example.timetoeat.domain.article.entity.MealLog;
import com.example.timetoeat.domain.article.repository.ArticleRepository;
import com.example.timetoeat.domain.article.repository.ArticleTagRepository;
import com.example.timetoeat.domain.article.repository.MealLogRepository;
import com.example.timetoeat.domain.invitation.adap.out.persistence.InvitationEntity;
import com.example.timetoeat.domain.invitation.adap.out.persistence.InvitationRepository;
import com.example.timetoeat.domain.invitation.domain.InvitationStatus;
import com.example.timetoeat.domain.member.entity.MemberEntity;
import com.example.timetoeat.domain.participation.adap.out.persistence.ParticipationEntity;
import com.example.timetoeat.domain.participation.adap.out.persistence.ParticipationRepository;
import com.example.timetoeat.domain.post.domain.Status;
import com.example.timetoeat.global.auth.dto.Oauth2UserInfo;
import com.example.timetoeat.global.auth.model.CustomOauth2User;
import com.example.timetoeat.global.auth.model.Role;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.context.annotation.Primary;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.RequestPostProcessor;

import java.time.*;

import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.authentication;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

/** #357 마이페이지 통계: 숫자가 DB 행과 맞고, 남의 글이 섞이지 않고, 기간 검사가 계약대로다. 시계는 고정한다. */
@AutoConfigureMockMvc
@Import(MyStatisticsIT.FixedClock.class)
class MyStatisticsIT extends QaIntegrationSupport {

    static final ZoneId SEOUL = ZoneId.of("Asia/Seoul");
    static final LocalDateTime NOW = LocalDateTime.of(2026, 11, 15, 12, 0);
    static final LocalDate TODAY = NOW.toLocalDate();

    @TestConfiguration
    static class FixedClock {
        @Bean
        @Primary
        Clock fixedClock() {
            return Clock.fixed(NOW.atZone(SEOUL).toInstant(), SEOUL);
        }
    }

    @Autowired MockMvc mvc;
    @Autowired ArticleRepository articles;
    @Autowired ArticleTagRepository tags;
    @Autowired MealLogRepository mealLogs;
    @Autowired ParticipationRepository participations;
    @Autowired InvitationRepository invitations;

    private RequestPostProcessor as(long memberId) {
        var user = new CustomOauth2User(Oauth2UserInfo.fromJwt(memberId, "qa", "qa@qa.test", Role.ROLE_MEMBER));
        return authentication(new UsernamePasswordAuthenticationToken(user, null, user.getAuthorities()));
    }

    private Article article(MemberEntity author, LocalDate date, LocalTime time, MemberEntity... tagged) {
        var a = articles.save(Article.builder().author(author).imageUrl("https://cdn.example.invalid/s.png")
                .mealDate(date).mealTime(time).build());
        for (var t : tagged) { // 통계·목록은 수락된 태그만 센다(#350)
            var tag = ArticleTag.of(t, a);
            tag.accept(java.time.LocalDateTime.now());
            tags.save(tag);
        }
        return a;
    }

    private void meal(Article a, MemberEntity m, String code, String label) {
        mealLogs.save(MealLog.builder().article(a).member(m).code(code).label(label).confidence(0.9)
                .tsUtc(Instant.parse("2026-11-01T00:00:00Z")).build());
    }

    private long confirmedPost(MemberEntity owner, MemberEntity participant, LocalDateTime meetingAt) {
        var p = savePost(owner, 1, Status.CLOSED, meetingAt.minusHours(1), meetingAt);
        if (participant != null) participations.save(new ParticipationEntity(p, participant));
        jdbc.update("insert into confirmed_meeting(post_id, restaurant) values (?, ?)", p.getId(), "초밥집");
        return p.getId();
    }

    private void confirmedInvitation(MemberEntity inviter, MemberEntity invitee, LocalDateTime meetingAt) {
        var i = invitations.save(new InvitationEntity(null, inviter, invitee, "밥 먹자", InvitationStatus.APPROVED, NOW.minusDays(5)));
        jdbc.update("insert into confirmed_invitation_meeting(invitation_id, meeting_at, location, restaurant) values (?, ?, ?, ?)",
                i.getId(), meetingAt, "강남역", "국밥집");
    }

    private long q(String sql, Object... args) {
        return jdbc.queryForObject(sql, Long.class, args);
    }

    @Test
    void statisticsMatchTheRowsAndIgnoreOtherPeoplesData() throws Exception {
        var me = member("통계나");
        var friend = member("통계친구");
        var other = member("통계남");

        var a1 = article(me, TODAY.minusDays(1), LocalTime.of(8, 30), friend);   // 아침, 태그 있음
        var a2 = article(me, TODAY.minusDays(1), LocalTime.of(12, 0));           // 점심, 같은 날
        var a3 = article(me, TODAY.minusDays(3), LocalTime.of(19, 0));           // 저녁
        var a4 = article(me, TODAY.minusDays(3), LocalTime.of(23, 30));          // 야식
        article(me, TODAY.minusDays(40), LocalTime.of(12, 0));                   // 기본 30일 밖
        meal(a1, me, "KOR001", "김치찌개");
        meal(a1, friend, "KOR001", "김치찌개");
        meal(a2, me, "KOR001", "김치찌개");
        meal(a3, me, "JPN001", "초밥");
        meal(a4, me, "CHN001", "짜장면");

        var f1 = article(friend, TODAY.minusDays(2), LocalTime.of(13, 0), me);   // 내가 태그된 남의 글
        meal(f1, me, "JPN001", "초밥");
        meal(f1, friend, "JPN001", "초밥");
        var o1 = article(other, TODAY, LocalTime.of(10, 0), friend);              // 나와 무관
        meal(o1, other, "KOR002", "비빔밥");
        meal(o1, friend, "KOR002", "비빔밥");

        // 약속: 주인(지남), 참여자(지남), 초대받음(지남) = 3. 아직 안 만난 것·확정 안 된 것·남의 것·기간 밖은 빠진다
        confirmedPost(me, friend, NOW.minusDays(1));
        confirmedPost(friend, me, NOW.minusDays(2));
        confirmedInvitation(friend, me, NOW.minusHours(3));
        confirmedPost(me, friend, NOW.plusHours(1));
        savePost(me, 1, Status.CLOSED, NOW.minusDays(2), NOW.minusDays(1));
        confirmedPost(other, friend, NOW.minusDays(1));
        confirmedInvitation(me, friend, NOW.minusDays(45));

        LocalDate from = TODAY.minusDays(29);
        long mealCount = q("select count(*) from article where author_id=? and meal_date between ? and ?", me.getId(), from, TODAY);
        long mealDays = q("select count(distinct meal_date) from article where author_id=? and meal_date between ? and ?", me.getId(), from, TODAY);
        long tagged = q("select count(distinct a.id) from article a join article_tag t on t.article_id=a.id "
                + "where t.tagged_member_id=? and a.author_id<>? and a.meal_date between ? and ?", me.getId(), me.getId(), from, TODAY);
        long mineWithTags = q("select count(*) from article a where a.author_id=? and a.meal_date between ? and ? "
                + "and exists (select 1 from article_tag t where t.article_id=a.id)", me.getId(), from, TODAY);

        mvc.perform(get("/api/v1/members/me/statistics").with(as(me.getId())))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value("OK"))
                .andExpect(jsonPath("$.data.from").value(from.toString()))
                .andExpect(jsonPath("$.data.to").value(TODAY.toString()))
                .andExpect(jsonPath("$.data.mealCount").value(mealCount))
                .andExpect(jsonPath("$.data.mealCount").value(4))
                .andExpect(jsonPath("$.data.mealDays").value(mealDays))
                .andExpect(jsonPath("$.data.mealDays").value(2))
                .andExpect(jsonPath("$.data.taggedCount").value(tagged))
                .andExpect(jsonPath("$.data.taggedCount").value(1))
                .andExpect(jsonPath("$.data.togetherCount").value(mineWithTags + tagged))
                .andExpect(jsonPath("$.data.togetherCount").value(2))
                .andExpect(jsonPath("$.data.meetingsCompleted").value(3))
                // 김치찌개 2(a1, a2), 초밥 2(a3, f1), 짜장면 1. 동률은 label 순. 남의 meal_log(비빔밥)는 없다
                .andExpect(jsonPath("$.data.topFoods.length()").value(3))
                .andExpect(jsonPath("$.data.topFoods[0].label").value("김치찌개"))
                .andExpect(jsonPath("$.data.topFoods[0].code").value("KOR001"))
                .andExpect(jsonPath("$.data.topFoods[0].count").value(2))
                .andExpect(jsonPath("$.data.topFoods[1].label").value("초밥"))
                .andExpect(jsonPath("$.data.topFoods[1].count").value(2))
                .andExpect(jsonPath("$.data.topFoods[2].label").value("짜장면"))
                .andExpect(jsonPath("$.data.topFoods[2].count").value(1))
                .andExpect(jsonPath("$.data.timeOfDay.breakfast").value(1))
                .andExpect(jsonPath("$.data.timeOfDay.lunch").value(1))
                .andExpect(jsonPath("$.data.timeOfDay.dinner").value(1))
                .andExpect(jsonPath("$.data.timeOfDay.lateNight").value(1));

        // 남(other)의 통계에는 내 글·태그가 없다
        mvc.perform(get("/api/v1/members/me/statistics").with(as(other.getId())))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.mealCount").value(1))
                .andExpect(jsonPath("$.data.taggedCount").value(0))
                .andExpect(jsonPath("$.data.togetherCount").value(1))
                .andExpect(jsonPath("$.data.meetingsCompleted").value(1))
                .andExpect(jsonPath("$.data.topFoods.length()").value(1))
                .andExpect(jsonPath("$.data.topFoods[0].label").value("비빔밥"));

        // 기간을 넓히면 40일 전 글과 45일 전 약속이 들어온다
        mvc.perform(get("/api/v1/members/me/statistics").param("from", TODAY.minusDays(60).toString())
                        .param("to", TODAY.toString()).with(as(me.getId())))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.mealCount").value(5))
                .andExpect(jsonPath("$.data.mealDays").value(3))
                .andExpect(jsonPath("$.data.meetingsCompleted").value(4));
    }

    @Test
    void tagsAreCountedOncePerArticle() throws Exception {
        var me = member("태그나");
        var f1 = member("태그친구1");
        var f2 = member("태그친구2");
        article(me, TODAY, LocalTime.NOON, f1, f2);               // 태그 2명이어도 같이 먹은 글 1
        article(f1, TODAY, LocalTime.NOON, me, f2);               // 나와 다른 사람이 함께 태그된 남의 글 1
        article(f2, TODAY.minusDays(1), LocalTime.NOON, me, f1);  // 1
        mvc.perform(get("/api/v1/members/me/statistics").with(as(me.getId())))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.mealCount").value(1))
                .andExpect(jsonPath("$.data.taggedCount").value(2))
                .andExpect(jsonPath("$.data.togetherCount").value(3));
    }

    @Test
    void invalidPeriodsAre400() throws Exception {
        var me = member("기간나");
        String[][] bad = {
                {TODAY.toString(), TODAY.minusDays(1).toString()},           // from > to
                {TODAY.minusDays(1).toString(), TODAY.plusDays(1).toString()}, // to > 오늘
                {TODAY.minusDays(366).toString(), TODAY.toString()},          // 367일
                {TODAY.minusDays(3).toString(), null},                        // 한쪽만
                {"2026/11/01", TODAY.toString()},                              // 형식
                {"2026-02-30", "2026-03-01"},                                  // 없는 날짜
        };
        for (String[] p : bad) {
            var req = get("/api/v1/members/me/statistics").with(as(me.getId()));
            if (p[0] != null) req.param("from", p[0]);
            if (p[1] != null) req.param("to", p[1]);
            mvc.perform(req).andExpect(status().isBadRequest()).andExpect(jsonPath("$.code").value("INVALID_PERIOD"));
            var list = get("/api/v1/members/me/articles").with(as(me.getId()));
            if (p[0] != null) list.param("from", p[0]);
            if (p[1] != null) list.param("to", p[1]);
            mvc.perform(list).andExpect(status().isBadRequest()).andExpect(jsonPath("$.code").value("INVALID_PERIOD"));
        }
        mvc.perform(get("/api/v1/members/me/statistics").param("to", TODAY.toString()).with(as(me.getId())))
                .andExpect(status().isBadRequest()).andExpect(jsonPath("$.code").value("INVALID_PERIOD"));
        // 366일(양끝 포함)은 된다
        mvc.perform(get("/api/v1/members/me/statistics").param("from", TODAY.minusDays(365).toString())
                        .param("to", TODAY.toString()).with(as(me.getId())))
                .andExpect(status().isOk());
        mvc.perform(get("/api/v1/members/me/statistics")).andExpect(status().isUnauthorized());
    }

    @Test
    void defaultIsTheLast30DaysIncludingToday() throws Exception {
        var me = member("기본나");
        article(me, TODAY, LocalTime.of(7, 0));
        article(me, TODAY.minusDays(29), LocalTime.of(5, 0));   // 30일째(포함)
        article(me, TODAY.minusDays(30), LocalTime.of(12, 0));  // 31일째(제외)
        mvc.perform(get("/api/v1/members/me/statistics").with(as(me.getId())))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.from").value(TODAY.minusDays(29).toString()))
                .andExpect(jsonPath("$.data.to").value(TODAY.toString()))
                .andExpect(jsonPath("$.data.mealCount").value(2))
                .andExpect(jsonPath("$.data.timeOfDay.breakfast").value(2))
                .andExpect(jsonPath("$.data.timeOfDay.lunch").value(0))
                .andExpect(jsonPath("$.data.topFoods.length()").value(0));
    }

    @Test
    void myArticlesByTypeAndPeriodKeepTheSameShape() throws Exception {
        var me = member("목록나");
        var friend = member("목록친구");
        var other = member("목록남");
        var mine = article(me, TODAY.minusDays(1), LocalTime.NOON, friend);
        var mineOld = article(me, TODAY.minusDays(50), LocalTime.NOON);
        var taggedRecent = article(friend, TODAY.minusDays(2), LocalTime.NOON, me);
        var taggedOld = article(friend, TODAY.minusDays(40), LocalTime.NOON, me);
        article(other, TODAY, LocalTime.NOON, friend);

        // 기존 호출(인자 없음)은 그대로 내가 쓴 전체 글
        mvc.perform(get("/api/v1/members/me/articles").with(as(me.getId())))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.totalElements").value(2))
                .andExpect(jsonPath("$.data.content[0].articleId").value(mineOld.getId()))
                .andExpect(jsonPath("$.data.content[1].articleId").value(mine.getId()))
                .andExpect(jsonPath("$.data.content[1].taggedMemberIds[0]").value(friend.getId()));

        mvc.perform(get("/api/v1/members/me/articles").param("type", "written")
                        .param("from", TODAY.minusDays(29).toString()).param("to", TODAY.toString()).with(as(me.getId())))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.totalElements").value(1))
                .andExpect(jsonPath("$.data.content[0].articleId").value(mine.getId()));

        // type=tagged: 내가 태그된 남의 글만(내 글·남끼리 글 없음), 최신순, 같은 요약 모양
        mvc.perform(get("/api/v1/members/me/articles").param("type", "tagged").with(as(me.getId())))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.totalElements").value(2))
                .andExpect(jsonPath("$.data.content[0].articleId").value(taggedOld.getId()))
                .andExpect(jsonPath("$.data.content[1].articleId").value(taggedRecent.getId()))
                .andExpect(jsonPath("$.data.content[1].authorId").value(friend.getId()))
                .andExpect(jsonPath("$.data.content[1].taggedMemberIds[0]").value(me.getId()))
                .andExpect(jsonPath("$.data.content[1].likedByMe").value(false));

        mvc.perform(get("/api/v1/members/me/articles").param("type", "tagged")
                        .param("from", TODAY.minusDays(29).toString()).param("to", TODAY.toString())
                        .param("page", "0").param("size", "1").with(as(me.getId())))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.totalElements").value(1))
                .andExpect(jsonPath("$.data.content.length()").value(1))
                .andExpect(jsonPath("$.data.content[0].articleId").value(taggedRecent.getId()));

        mvc.perform(get("/api/v1/members/me/articles").param("type", "mine").with(as(me.getId())))
                .andExpect(status().isBadRequest());
    }
}
