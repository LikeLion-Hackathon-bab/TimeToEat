package com.example.timetoeat.qa;

import com.example.timetoeat.domain.article.dto.request.CreateCommentRequest;
import com.example.timetoeat.domain.article.dto.response.CommentResponse;
import com.example.timetoeat.domain.article.entity.Article;
import com.example.timetoeat.domain.article.entity.UploadMethod;
import com.example.timetoeat.domain.article.repository.ArticleRepository;
import com.example.timetoeat.domain.article.service.ArticleCommandService;
import com.example.timetoeat.domain.article.service.ArticleQueryService;
import com.example.timetoeat.domain.member.entity.MemberEntity;
import com.example.timetoeat.domain.notification.event.NotificationEvents.CommentCreated;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.test.context.event.ApplicationEvents;
import org.springframework.test.context.event.RecordApplicationEvents;

import java.time.LocalDate;
import java.time.LocalTime;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

/**
 * 답글에 단 답글(#292). 목록은 원댓글과 그 바로 아래 답글만 보여 주므로, 더 깊게 저장되면 화면에서 사라지고
 * 댓글 수가 어긋났다. 답글의 답글은 원댓글 바로 아래에 저장하고, 이미 깊게 저장된 글도 목록에 나와야 한다.
 */
@RecordApplicationEvents
class NestedReplyIT extends QaIntegrationSupport {
    @Autowired ArticleCommandService cmd;
    @Autowired ArticleQueryService query;
    @Autowired ArticleRepository articles;
    @Autowired ApplicationEvents events;

    private Article article(MemberEntity author) {
        return articles.save(Article.builder().author(author).imageUrl("https://cdn.example.invalid/n.jpg")
                .mealDate(LocalDate.now()).mealTime(LocalTime.NOON).method(UploadMethod.CAMERA).build());
    }

    private Long comment(Article a, MemberEntity who, Long parent, String text) {
        return cmd.addComment(a.getId(), who.getId(), CreateCommentRequest.builder().parentCommentId(parent).content(text).build());
    }

    private int count(String sql, long id) { return jdbc.queryForObject(sql, Integer.class, id); }

    @Test
    void replyToReplyIsStoredUnderRootAndListed() {
        var owner = member("글쓴이");
        var friend = member("친구");
        befriend(owner, friend); // 글쓴이의 친구만 댓글을 단다(#316)
        Article a = article(owner);
        Long root = comment(a, friend, null, "원댓글");
        Long reply = comment(a, owner, root, "답글");

        Long deep = comment(a, friend, reply, "답글의 답글");

        assertEquals(root, jdbc.queryForObject("select parent_id from article_comment where id=?", Long.class, deep),
                "답글의 답글은 원댓글 바로 아래에 저장");
        List<CommentResponse> list = query.getCommentsFlat(a.getId(), a.getAuthor().getId());
        assertEquals(List.of(root, reply, deep), list.stream().map(CommentResponse::getCommentId).toList(), "목록에 세 글 모두");
        assertEquals(root, list.get(2).getParentCommentId());
        assertEquals(3, count("select comment_count from article where id=?", a.getId()));
        // 알림은 누른 답글을 쓴 사람(글쓴이)에게 간다
        CommentCreated last = events.stream(CommentCreated.class).reduce((x, y) -> y).orElseThrow();
        assertEquals(deep, last.commentId());
        assertEquals(reply, last.parentCommentId());
        assertEquals(owner.getId(), last.parentAuthorId());
    }

    @Test
    void deepReplySavedBeforeTheFixIsListedUnderRoot() {
        var owner = member("글쓴이");
        var friend = member("친구");
        befriend(owner, friend); // 글쓴이의 친구만 댓글을 단다(#316)
        Article a = article(owner);
        Long root = comment(a, friend, null, "원댓글");
        Long reply = comment(a, owner, root, "답글");
        Long deep = comment(a, friend, root, "예전에 깊게 저장된 답글");
        jdbc.update("update article_comment set parent_id=? where id=?", reply, deep); // 수정 전 저장 모양

        List<CommentResponse> list = query.getCommentsFlat(a.getId(), a.getAuthor().getId());

        assertEquals(List.of(root, reply, deep), list.stream().map(CommentResponse::getCommentId).toList());
        assertNull(list.get(0).getParentCommentId());
        assertEquals(root, list.get(2).getParentCommentId(), "화면이 원댓글 아래에 그리도록 원댓글 id 를 준다");
    }

    @Test
    void deletingRootWithDeepRepliesKeepsCountEqualToLiveRows() {
        var owner = member("글쓴이");
        var friend = member("친구");
        befriend(owner, friend); // 글쓴이의 친구만 댓글을 단다(#316)
        Article a = article(owner);
        Long root = comment(a, friend, null, "원댓글");
        Long reply = comment(a, owner, root, "답글");
        Long deep = comment(a, friend, root, "예전에 깊게 저장된 답글");
        jdbc.update("update article_comment set parent_id=? where id=?", reply, deep);
        comment(a, friend, null, "다른 댓글");

        cmd.deleteComment(root, friend.getId());

        // 답글이 있는 원댓글은 자리만 남고(#346) 아래 글은 그대로다. 개수는 살아 있는 댓글만 센다.
        int live = count("select count(*) from article_comment where article_id=? and deleted_at is null", a.getId());
        assertEquals(3, live, "답글 둘과 다른 댓글이 남음");
        assertEquals(live, count("select comment_count from article where id=?", a.getId()));
    }

    @Test
    void deletingOneReplyOnlyRemovesThatReply() {
        var owner = member("글쓴이");
        var friend = member("친구");
        befriend(owner, friend); // 글쓴이의 친구만 댓글을 단다(#316)
        Article a = article(owner);
        Long root = comment(a, friend, null, "원댓글");
        Long reply = comment(a, owner, root, "답글");
        Long deep = comment(a, friend, reply, "답글의 답글");

        cmd.deleteComment(reply, owner.getId());

        assertEquals(List.of(root, deep), query.getCommentsFlat(a.getId(), a.getAuthor().getId()).stream().map(CommentResponse::getCommentId).toList(),
                "가운데 답글만 지워지고 뒤에 단 답글은 남는다");
        assertEquals(2, count("select comment_count from article where id=?", a.getId()));
    }
}
