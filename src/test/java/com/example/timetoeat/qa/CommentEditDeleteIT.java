package com.example.timetoeat.qa;

import com.example.timetoeat.domain.article.dto.request.CreateCommentRequest;
import com.example.timetoeat.domain.article.dto.request.UpdateCommentRequest;
import com.example.timetoeat.domain.article.dto.response.CommentResponse;
import com.example.timetoeat.domain.article.entity.Article;
import com.example.timetoeat.domain.article.entity.UploadMethod;
import com.example.timetoeat.domain.article.exception.ArticleErrorCode;
import com.example.timetoeat.domain.article.repository.ArticleRepository;
import com.example.timetoeat.domain.article.service.ArticleCommandService;
import com.example.timetoeat.domain.article.service.ArticleQueryService;
import com.example.timetoeat.domain.member.entity.MemberEntity;
import com.example.timetoeat.domain.notification.event.NotificationEvents.CommentCreated;
import com.example.timetoeat.global.error.exception.CustomException;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.test.context.event.ApplicationEvents;
import org.springframework.test.context.event.RecordApplicationEvents;

import java.time.LocalDate;
import java.time.LocalTime;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

/**
 * 댓글 고치기와 답글이 있는 댓글 지우기(#346).
 * 고치기는 쓴 사람만 한다. 답글이 있는 댓글을 지우면 자리만 남고 답글은 그대로 보인다.
 */
@RecordApplicationEvents
class CommentEditDeleteIT extends QaIntegrationSupport {
    @Autowired ArticleCommandService cmd;
    @Autowired ArticleQueryService query;
    @Autowired ArticleRepository articles;
    @Autowired ApplicationEvents events;

    private Article article(MemberEntity author) {
        return articles.save(Article.builder().author(author).imageUrl("https://cdn.example.invalid/e.jpg")
                .mealDate(LocalDate.now()).mealTime(LocalTime.NOON).method(UploadMethod.CAMERA).build());
    }

    private Long comment(Article a, MemberEntity who, Long parent, String text) {
        return cmd.addComment(a.getId(), who.getId(), CreateCommentRequest.builder().parentCommentId(parent).content(text).build());
    }

    private int commentCount(Article a) {
        return jdbc.queryForObject("select comment_count from article where id=?", Integer.class, a.getId());
    }

    private int rows(Article a) {
        return jdbc.queryForObject("select count(*) from article_comment where article_id=?", Integer.class, a.getId());
    }

    private static ArticleErrorCode code(Runnable r) {
        CustomException e = assertThrows(CustomException.class, r::run);
        return (ArticleErrorCode) e.getBaseError();
    }

    @Test
    void authorEditsOwnComment() {
        var owner = member("글쓴이");
        var friend = member("친구");
        befriend(owner, friend); // 글쓴이의 친구만 댓글을 단다(#316)
        Article a = article(owner);
        Long root = comment(a, friend, null, "맛있겟다");
        Long reply = comment(a, owner, root, "고마워");
        long eventsBefore = events.stream(CommentCreated.class).count();

        CommentResponse res = cmd.updateComment(a.getId(), root, friend.getId(), new UpdateCommentRequest("맛있겠다"));
        CommentResponse replyRes = cmd.updateComment(a.getId(), reply, owner.getId(), new UpdateCommentRequest("고마워!"));

        assertEquals("맛있겠다", res.getContent());
        assertNotNull(res.getEditedAt());
        assertNull(res.getParentCommentId());
        assertEquals(root, replyRes.getParentCommentId(), "답글은 원댓글 아래로");
        List<CommentResponse> list = query.getCommentsFlat(a.getId(), a.getAuthor().getId());
        assertEquals("맛있겠다", list.get(0).getContent());
        assertNotNull(list.get(0).getEditedAt(), "목록에도 고친 시각");
        assertEquals("고마워!", list.get(1).getContent());
        assertEquals(2, commentCount(a), "개수는 그대로");
        assertEquals(eventsBefore, events.stream(CommentCreated.class).count(), "고치기는 알림을 보내지 않음");
    }

    @Test
    void sameContentDoesNotMarkEdited() {
        var owner = member("글쓴이");
        Article a = article(owner);
        Long c = comment(a, owner, null, "그대로");

        CommentResponse res = cmd.updateComment(a.getId(), c, owner.getId(), new UpdateCommentRequest("그대로"));

        assertNull(res.getEditedAt());
    }

    @Test
    void onlyCommentAuthorCanEdit() {
        var owner = member("글쓴이");
        var friend = member("친구");
        befriend(owner, friend); // 글쓴이의 친구만 댓글을 단다(#316)
        Article a = article(owner);
        Article other = article(owner);
        Long c = comment(a, friend, null, "친구 댓글");

        assertEquals(ArticleErrorCode.NO_PERMISSION,
                code(() -> cmd.updateComment(a.getId(), c, owner.getId(), new UpdateCommentRequest("글쓴이가 바꿈"))),
                "글쓴이라도 남의 댓글은 못 고침");
        assertEquals(ArticleErrorCode.COMMENT_NOT_FOUND,
                code(() -> cmd.updateComment(other.getId(), c, friend.getId(), new UpdateCommentRequest("다른 글 주소"))));
        assertEquals(ArticleErrorCode.COMMENT_NOT_FOUND,
                code(() -> cmd.updateComment(a.getId(), 999_999L, friend.getId(), new UpdateCommentRequest("없는 댓글"))));
        assertEquals("친구 댓글", jdbc.queryForObject("select content from article_comment where id=?", String.class, c));
    }

    @Test
    void cannotEditOwnCommentWhenArticleNoLongerVisible() {
        var owner = member("글쓴이");
        var friend = member("친구");
        var stranger = member("모르는 사람");
        befriend(owner, friend);
        Article a = article(owner);
        Long c = comment(a, friend, null, "친구 댓글");

        assertEquals(ArticleErrorCode.ARTICLE_NOT_FOUND,
                code(() -> cmd.updateComment(a.getId(), c, stranger.getId(), new UpdateCommentRequest("남이 바꿈"))),
                "글을 볼 수 없는 사람은 댓글이 있는지도 모르게 404");
        jdbc.update("update article set visibility='PRIVATE' where id=?", a.getId());
        assertEquals(ArticleErrorCode.ARTICLE_NOT_FOUND,
                code(() -> cmd.updateComment(a.getId(), c, friend.getId(), new UpdateCommentRequest("나만 보기 뒤에 고침"))),
                "나만 보기로 바뀐 글의 내 댓글은 고칠 수 없다");
        assertEquals("친구 댓글", jdbc.queryForObject("select content from article_comment where id=?", String.class, c));
    }

    @Test
    void deletingRootWithReplyLeavesPlaceholder() {
        var owner = member("글쓴이");
        var friend = member("친구");
        befriend(owner, friend); // 글쓴이의 친구만 댓글을 단다(#316)
        Article a = article(owner);
        Long root = comment(a, friend, null, "지울 댓글");
        Long reply = comment(a, owner, root, "남을 답글");

        cmd.deleteComment(root, friend.getId());

        assertEquals("", jdbc.queryForObject("select content from article_comment where id=?", String.class, root),
                "지운 내용은 DB에도 남기지 않음");
        List<CommentResponse> list = query.getCommentsFlat(a.getId(), a.getAuthor().getId());
        assertEquals(List.of(root, reply), list.stream().map(CommentResponse::getCommentId).toList());
        assertTrue(list.get(0).isDeleted());
        assertNull(list.get(0).getAuthorId(), "지운 댓글은 누가 썼는지 안 보임");
        assertEquals("", list.get(0).getContent());
        assertEquals(root, list.get(1).getParentCommentId());
        assertEquals("남을 답글", list.get(1).getContent());
        assertEquals(1, commentCount(a), "살아 있는 댓글만 센다");

        assertEquals(ArticleErrorCode.COMMENT_NOT_FOUND, code(() -> cmd.deleteComment(root, friend.getId())), "다시 지우면 404");
        assertEquals(ArticleErrorCode.COMMENT_NOT_FOUND,
                code(() -> cmd.updateComment(a.getId(), root, friend.getId(), new UpdateCommentRequest("되살리기"))));
        assertEquals(ArticleErrorCode.PARENT_COMMENT_NOT_FOUND, code(() -> comment(a, owner, root, "지운 자리에 답글")));
        Long reply2 = comment(a, friend, reply, "남은 답글에 답글");
        assertEquals(root, jdbc.queryForObject("select parent_id from article_comment where id=?", Long.class, reply2));
        assertEquals(2, commentCount(a));
    }

    @Test
    void lastReplyDeletedRemovesPlaceholder() {
        var owner = member("글쓴이");
        var friend = member("친구");
        befriend(owner, friend); // 글쓴이의 친구만 댓글을 단다(#316)
        Article a = article(owner);
        Long root = comment(a, friend, null, "원댓글");
        Long reply1 = comment(a, owner, root, "답글1");
        Long reply2 = comment(a, friend, root, "답글2");
        cmd.deleteComment(root, friend.getId());

        cmd.deleteComment(reply1, owner.getId());
        assertEquals(2, rows(a), "답글이 하나 남아 자리도 남음");

        cmd.deleteComment(reply2, friend.getId());
        assertEquals(0, rows(a), "마지막 답글이 지워지면 자리도 지움");
        assertEquals(0, commentCount(a));
        assertTrue(query.getCommentsFlat(a.getId(), a.getAuthor().getId()).isEmpty());
    }

    @Test
    void articleOwnerDeletingRootWithReplyAlsoLeavesPlaceholder() {
        var owner = member("글쓴이");
        var friend = member("친구");
        befriend(owner, friend); // 글쓴이의 친구만 댓글을 단다(#316)
        var friend2 = member("친구2");
        befriend(owner, friend2);
        Article a = article(owner);
        Long root = comment(a, friend, null, "친구 댓글");
        comment(a, friend2, root, "다른 친구 답글");

        cmd.deleteComment(root, owner.getId());

        assertEquals(2, rows(a));
        assertEquals(1, commentCount(a));
    }

    @Test
    void commentWithoutReplyIsRemoved() {
        var owner = member("글쓴이");
        Article a = article(owner);
        Long c = comment(a, owner, null, "혼자 댓글");

        cmd.deleteComment(c, owner.getId());

        assertEquals(0, rows(a));
        assertEquals(0, commentCount(a));
    }
}
