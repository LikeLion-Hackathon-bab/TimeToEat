package com.example.timetoeat.qa;

import com.example.timetoeat.domain.article.entity.Article;
import com.example.timetoeat.domain.article.entity.UploadMethod;
import com.example.timetoeat.domain.article.repository.ArticleRepository;
import com.example.timetoeat.domain.invitation.domain.Invitation;
import com.example.timetoeat.domain.invitation.domain.InvitationStatus;
import com.example.timetoeat.domain.invitation.domain.event.InvitationSentEvent;
import com.example.timetoeat.domain.invitation.domain.vo.InvitationId;
import com.example.timetoeat.domain.member.entity.MemberEntity;
import com.example.timetoeat.domain.member.entity.RefreshToken;
import com.example.timetoeat.domain.member.repository.RefreshTokenRepository;
import com.example.timetoeat.domain.member.service.WithdrawalDataEraser;
import com.example.timetoeat.domain.notification.event.NotificationEvents;
import com.example.timetoeat.domain.post.adap.out.persistence.PostEntity;
import com.example.timetoeat.domain.notification.service.NotificationEventRecorder;
import com.example.timetoeat.domain.notification.service.NotificationTriggerRecorder;
import com.example.timetoeat.domain.post.domain.vo.member.MemberId;
import com.example.timetoeat.global.auth.jwt.JwtProvider;
import jakarta.servlet.http.Cookie;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.transaction.support.TransactionTemplate;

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
    @Autowired NotificationEventRecorder eventRecorder;
    @Autowired WithdrawalDataEraser eraser;
    @Autowired TransactionTemplate tx;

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

    private long invitation(MemberEntity inviter, MemberEntity invitee, String status) {
        jdbc.update("insert into invitation (inviter_id, invitee_id, message, status, created_at) values (?, ?, '밥', ?, now())",
                inviter.getId(), invitee.getId(), status);
        return jdbc.queryForObject("select max(id) from invitation where inviter_id=? and invitee_id=?",
                Long.class, inviter.getId(), invitee.getId());
    }

    private void notify(MemberEntity receiver, String type, String body, String url, String key) {
        jdbc.update("insert into notification (receiver_id, category, type, title, body, url, is_read, dedup_key, created_at, updated_at) "
                + "values (?, 'ALARM', ?, '알림', ?, ?, false, ?, now(), now())", receiver.getId(), type, body, url, key);
    }

    /** 초대 보냄 알림을 실제 기록 경로(NotificationEventRecorder)로 만든다. 키 모양을 시험에서 따로 짓지 않는다(#508). */
    private void inviteSent(long invitationId, MemberEntity inviter, MemberEntity invitee) {
        eventRecorder.record(new InvitationSentEvent(Invitation.withId(new InvitationId(invitationId),
                new MemberId(inviter.getId()), new MemberId(invitee.getId()), "밥", InvitationStatus.PENDING,
                java.time.LocalDateTime.now())));
    }

    private PostEntity room(MemberEntity owner, MemberEntity... joined) {
        var room = savePost(owner, 3, com.example.timetoeat.domain.post.domain.Status.CLOSED,
                java.time.LocalDateTime.now().minusMinutes(5), java.time.LocalDateTime.now().plusDays(1));
        for (var m : joined) jdbc.update("insert into participation (post_id, member_id) values (?, ?)", room.getId(), m.getId());
        return room;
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

    @Test
    void waitingRoomNoticeFromSameNamedMemberIsKept() throws Exception {
        // 이름은 유일하지 않다. 같은 방의 다른 "김민수"가 들어온 알림은 탈퇴하는 "김민수"의 것인지 알 수 없으므로 남긴다
        var owner = member("방장");
        var gone = member("김민수");
        var twin = member("김민수");
        var shared = room(owner, gone, twin);
        recorder.onRoomEntered(new NotificationEvents.RoomEntered(NotificationEvents.RoomKind.ANNOUNCEMENT, shared.getId(), twin.getId()));
        // 이름이 겹치지 않는 방에서는 탈퇴자의 알림을 지운다
        var alone = room(owner, gone);
        recorder.onRoomEntered(new NotificationEvents.RoomEntered(NotificationEvents.RoomKind.ANNOUNCEMENT, alone.getId(), gone.getId()));
        assertThat(jdbc.queryForList("select url from notification where receiver_id=? and type='MEETING_COORDINATING'",
                String.class, owner.getId()))
                .containsExactlyInAnyOrder("/announcement/waiting/" + shared.getId(), "/announcement/waiting/" + alone.getId());

        withdraw(gone);

        assertThat(jdbc.queryForList("select url from notification where receiver_id=? and type='MEETING_COORDINATING'",
                String.class, owner.getId())).containsExactly("/announcement/waiting/" + shared.getId());
    }

    @Test
    void reEraseAfterAnonymizationKeepsNoticeFromMemberNamedLikeWithdrawn() {
        // 정리 재실행은 이름을 '탈퇴한 회원'으로 바꾼 뒤 돈다. 같은 방에 그 이름을 쓰는 활성 회원이 있으면 그 알림은 남긴다
        var owner = member("방장2");
        var gone = member("곧탈퇴");
        var namesake = member(MemberEntity.WITHDRAWN_NAME);
        var shared = room(owner, gone, namesake);
        var alone = room(owner, gone);
        jdbc.update("update member set username=? where id=?", MemberEntity.WITHDRAWN_NAME, gone.getId());
        recorder.onRoomEntered(new NotificationEvents.RoomEntered(NotificationEvents.RoomKind.ANNOUNCEMENT, shared.getId(), namesake.getId()));
        recorder.onRoomEntered(new NotificationEvents.RoomEntered(NotificationEvents.RoomKind.ANNOUNCEMENT, alone.getId(), gone.getId()));
        assertThat(bodies(owner)).hasSize(2).allMatch(b -> b.startsWith(MemberEntity.WITHDRAWN_NAME + "님이 "));

        tx.executeWithoutResult(s -> eraser.erase(gone.getId()));

        assertThat(jdbc.queryForList("select url from notification where receiver_id=? and type='MEETING_COORDINATING'",
                String.class, owner.getId())).containsExactly("/announcement/waiting/" + shared.getId());
    }

    @Test
    void invitationNoticesFromWithdrawnMemberAreErased() throws Exception {
        var gone = member("초대탈퇴자");
        var friend = member("초대친구");
        var other = member("초대남은이");
        long sent = invitation(gone, friend, "PENDING");      // gone 이 friend 를 초대
        long accepted = invitation(friend, gone, "APPROVED"); // friend 의 초대를 gone 이 수락
        long rejected = invitation(other, gone, "REJECTED");  // other 의 초대를 gone 이 거절
        long kept = invitation(other, friend, "PENDING");     // gone 과 무관한 초대
        inviteSent(sent, gone, friend);
        notify(friend, "INVITATION_ACCEPTED", "초대탈퇴자님이 초대를 수락했어요. 약속을 조율해 보세요.",
                "/invitation/waiting/" + accepted, "INVITATION_ACCEPTED:" + accepted);
        notify(other, "INVITATION_REJECTED", "초대탈퇴자님이 이번 초대는 어렵다고 했어요.", "/matching", "INVITATION_REJECTED:" + rejected);
        inviteSent(kept, other, friend);
        assertThat(bodies(friend)).contains("초대탈퇴자님이 함께 밥 먹자고 초대했어요.", "초대남은이님이 함께 밥 먹자고 초대했어요.");
        // gone 이 보낸 초대(sent)에 대한 수락 키는 gone 이 받는 쪽이므로 다른 회원 것을 지우지 않는지 확인용
        notify(other, "INVITATION_ACCEPTED", "초대친구님이 초대를 수락했어요. 약속을 조율해 보세요.",
                "/invitation/waiting/" + sent, "INVITATION_ACCEPTED:" + sent);

        withdraw(gone);

        assertThat(bodies(friend)).noneMatch(b -> b.contains("초대탈퇴자")).contains("초대남은이님이 함께 밥 먹자고 초대했어요.");
        assertThat(bodies(other)).noneMatch(b -> b.contains("초대탈퇴자"))
                .contains("초대친구님이 초대를 수락했어요. 약속을 조율해 보세요.");
    }
}
