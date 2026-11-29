package com.example.timetoeat.qa;

import com.example.timetoeat.domain.article.entity.Article;
import com.example.timetoeat.domain.article.entity.UploadMethod;
import com.example.timetoeat.domain.article.repository.ArticleRepository;
import com.example.timetoeat.domain.member.entity.MemberEntity;
import com.example.timetoeat.domain.member.entity.RefreshToken;
import com.example.timetoeat.domain.member.repository.RefreshTokenRepository;
import com.example.timetoeat.domain.notification.event.NotificationEvents;
import com.example.timetoeat.domain.notification.service.NotificationTriggerRecorder;
import com.example.timetoeat.global.auth.jwt.JwtProvider;
import jakarta.servlet.http.Cookie;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;

import java.time.LocalDate;
import java.time.LocalTime;
import java.util.Date;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * 탈퇴한 회원의 이름은 다른 회원의 알림함에도 남지 않아야 한다.
 * 알림 본문은 보낼 때의 이름("홍길동님이 ...")을 그대로 저장하므로, 탈퇴 때 그 회원이 일으킨 알림을 지운다.
 * 실제 MySQL 에서 돈다(QA_IT=1).
 */
@AutoConfigureMockMvc
class WithdrawalNotificationEraseIT extends QaIntegrationSupport {
    @Autowired MockMvc mvc;
    @Autowired JwtProvider jwt;
    @Autowired RefreshTokenRepository sessions;
    @Autowired ArticleRepository articles;
    @Autowired NotificationTriggerRecorder recorder;

    private long article(MemberEntity author) {
        return articles.save(Article.builder().author(author).imageUrl("https://img.example/n.jpg")
                .mealDate(LocalDate.now()).mealTime(LocalTime.NOON).method(UploadMethod.CAMERA).build()).getId();
    }

    private long comment(long articleId, MemberEntity author, Long parentId, String text) {
        jdbc.update("insert into article_comment (article_id, author_id, parent_id, content, created_at, updated_at) "
                + "values (?, ?, ?, ?, now(), now())", articleId, author.getId(), parentId, text);
        return jdbc.queryForObject("select max(id) from article_comment where author_id=?", Long.class, author.getId());
    }

    private long referral(MemberEntity inviter, MemberEntity redeemer) {
        befriend(inviter, redeemer);
        return jdbc.queryForObject("select max(id) from referral_code where inviter_id=? and used_by_id=?",
                Long.class, inviter.getId(), redeemer.getId());
    }

    private List<String> bodies(MemberEntity receiver) {
        return jdbc.queryForList("select body from notification where receiver_id=? order by id", String.class, receiver.getId());
    }

    private void withdraw(MemberEntity m) throws Exception {
        var tokens = jwt.issueToken(m, new Date());
        sessions.save(RefreshToken.create(m.getId(), tokens.getRefreshToken(), new Date(System.currentTimeMillis() + 3_600_000)));
        mvc.perform(delete("/api/v1/members/me").header("Authorization", "Bearer " + tokens.getAccessToken())
                        .cookie(new Cookie("refreshToken", tokens.getRefreshToken()))
                        .contentType(MediaType.APPLICATION_JSON).content("{\"confirmed\":true}"))
                .andExpect(status().isNoContent());
    }

    @Test
    void notificationsCausedByWithdrawnMemberAreErased() throws Exception {
        var gone = member("탈퇴예정자");
        var friend = member("남은친구");
        var other = member("다른사람");
        long friendReferral = referral(friend, gone); // gone 이 friend 의 코드로 가입
        befriend(gone, other);

        // 1. gone 의 글에 friend 가 태그됨
        long goneArticle = article(gone);
        jdbc.update("insert into article_tag(article_id, tagged_member_id) values (?, ?)", goneArticle, friend.getId());
        recorder.onArticleCreated(goneArticle, gone.getId());
        // 2. gone 이 friend 의 글에 좋아요
        long friendArticle = article(friend);
        recorder.onLiked(new NotificationEvents.PostLiked(friendArticle, friend.getId(), gone.getId()));
        // 3. gone 이 friend 의 글에 댓글, 4. other 의 댓글에 gone 이 답글
        long c1 = comment(friendArticle, gone, null, "맛있겠다");
        recorder.onComment(new NotificationEvents.CommentCreated(friendArticle, friend.getId(), c1, gone.getId(), null, null, "맛있겠다"));
        long otherComment = comment(friendArticle, other, null, "저도요");
        long c2 = comment(friendArticle, gone, otherComment, "같이 가요");
        recorder.onComment(new NotificationEvents.CommentCreated(friendArticle, friend.getId(), c2, gone.getId(),
                otherComment, other.getId(), "같이 가요"));
        // 5. gone 이 friend 의 공고에 참여
        var p = openPost(friend, 3);
        recorder.onJoined(new NotificationEvents.AnnouncementJoined(p.getId(), friend.getId(), gone.getId(), "강남역",
                1, 3, p.getExpiredAt()));
        // 6. gone 이 friend 의 추천 코드로 가입
        recorder.onReferral(new NotificationEvents.ReferralRedeemed(friendReferral, friend.getId(), gone.getId()));

        // 7. gone 이 friend 의 공고 대기실에 들어옴(other 도 같은 방)
        var room = savePost(friend, 3, com.example.timetoeat.domain.post.domain.Status.CLOSED,
                java.time.LocalDateTime.now().minusMinutes(5), java.time.LocalDateTime.now().plusDays(1));
        jdbc.update("insert into participation (post_id, member_id) values (?, ?)", room.getId(), gone.getId());
        jdbc.update("insert into participation (post_id, member_id) values (?, ?)", room.getId(), other.getId());
        recorder.onRoomEntered(new NotificationEvents.RoomEntered(NotificationEvents.RoomKind.ANNOUNCEMENT, room.getId(), gone.getId()));
        // 같은 방 사람 중 other 가 먼저 들어온 다른 방: friend 가 받은 알림은 other 의 것이라 남는다(회차당 한 번만 알림)
        var room2 = savePost(friend, 3, com.example.timetoeat.domain.post.domain.Status.CLOSED,
                java.time.LocalDateTime.now().minusMinutes(5), java.time.LocalDateTime.now().plusDays(1));
        jdbc.update("insert into participation (post_id, member_id) values (?, ?)", room2.getId(), gone.getId());
        jdbc.update("insert into participation (post_id, member_id) values (?, ?)", room2.getId(), other.getId());
        recorder.onRoomEntered(new NotificationEvents.RoomEntered(NotificationEvents.RoomKind.ANNOUNCEMENT, room2.getId(), other.getId()));

        // 지우면 안 되는 것: other 가 friend 에게 보낸 알림(다른 회원 id 가 gone id 로 끝나는 경우 포함)
        recorder.onLiked(new NotificationEvents.PostLiked(friendArticle, friend.getId(), other.getId()));
        long c3 = comment(friendArticle, other, null, "또 가요");
        recorder.onComment(new NotificationEvents.CommentCreated(friendArticle, friend.getId(), c3, other.getId(), null, null, "또 가요"));

        assertThat(bodies(friend)).anyMatch(b -> b.contains("탈퇴예정자"));
        assertThat(bodies(other)).anyMatch(b -> b.contains("탈퇴예정자"));

        withdraw(gone);

        assertThat(bodies(friend)).noneMatch(b -> b.contains("탈퇴예정자"));
        assertThat(bodies(other)).noneMatch(b -> b.contains("탈퇴예정자"));
        assertThat(bodies(friend)).contains("다른사람님이 내 식사 인증을 좋아해요.", "다른사람님: 또 가요",
                "다른사람님이 강남역 밥약 대기실에 들어왔어요.");
    }

    @Test
    void likeFromMemberWhoseIdEndsWithWithdrawnIdIsKept() throws Exception {
        // POST_LIKED:{글}:{누른 사람} 의 끝 자리만 보고 지우면 id 15 탈퇴에 id 115 알림이 지워진다
        var author = member("글쓴이");
        var gone = member("탈퇴자");
        long a = article(author);
        jdbc.update("insert into notification (receiver_id, category, type, title, body, url, is_read, dedup_key, created_at, updated_at) "
                        + "values (?, 'ALARM', 'POST_LIKED', '좋아요를 받았어요', '팬님이 내 식사 인증을 좋아해요.', ?, false, ?, now(), now())",
                author.getId(), "/post/" + a, "POST_LIKED:" + a + ":1" + gone.getId());
        withdraw(gone);
        assertThat(bodies(author)).contains("팬님이 내 식사 인증을 좋아해요.");
    }
}
