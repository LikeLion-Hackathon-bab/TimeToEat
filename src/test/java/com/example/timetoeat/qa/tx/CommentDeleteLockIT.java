package com.example.timetoeat.qa.tx;

import com.example.timetoeat.domain.article.dto.request.CreateCommentRequest;
import com.example.timetoeat.domain.article.entity.Article;
import com.example.timetoeat.domain.article.entity.UploadMethod;
import com.example.timetoeat.domain.article.repository.ArticleRepository;
import com.example.timetoeat.domain.article.service.ArticleCommandService;
import com.example.timetoeat.qa.QaIntegrationSupport;
import org.junit.jupiter.api.RepeatedTest;
import org.springframework.beans.factory.annotation.Autowired;

import java.time.LocalDate;
import java.time.LocalTime;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.assertEquals;

/**
 * 댓글 삭제와 그 댓글의 답글 작성이 동시에 오면 comment_count가 실제 댓글 수와 같아야 한다.
 * 삭제가 답글 수를 글 잠금 전에 세면, 잠금을 기다리는 사이 달린 답글을 빼먹고 덜 줄인다.
 */
class CommentDeleteLockIT extends QaIntegrationSupport {
    @Autowired ArticleCommandService cmd;
    @Autowired ArticleRepository articles;

    @RepeatedTest(3)
    void deleteParentWhileReplyIsAddedKeepsCount() throws Exception {
        var owner = member("글쓴이");
        var friend = member("친구");
        befriend(owner, friend); // 댓글은 글쓴이의 친구만
        int drift = 0;
        for (int round = 0; round < 15; round++) {
            Article a = articles.save(Article.builder().author(owner).imageUrl("https://img.example/c.jpg")
                    .mealDate(LocalDate.of(2026, 11, 28)).mealTime(LocalTime.NOON).method(UploadMethod.CAMERA).build());
            Long parent = cmd.addComment(a.getId(), friend.getId(), CreateCommentRequest.builder().content("부모").build());
            cmd.addComment(a.getId(), owner.getId(), CreateCommentRequest.builder().parentCommentId(parent).content("답글1").build());

            var start = new CyclicBarrier(2);
            var pool = Executors.newFixedThreadPool(2);
            var add = pool.submit(() -> { start.await();
                try { cmd.addComment(a.getId(), owner.getId(), CreateCommentRequest.builder().parentCommentId(parent).content("답글2").build()); }
                catch (RuntimeException ignore) { } // 부모가 먼저 지워지면 PARENT_COMMENT_NOT_FOUND
                return null; });
            var del = pool.submit(() -> { start.await(); cmd.deleteComment(parent, friend.getId()); return null; });
            add.get(30, TimeUnit.SECONDS);
            del.get(30, TimeUnit.SECONDS);
            pool.shutdownNow();

            int count = jdbc.queryForObject("select comment_count from article where id=?", Integer.class, a.getId());
            int rows = jdbc.queryForObject("select count(*) from article_comment where article_id=? and deleted_at is null", Integer.class, a.getId());
            if (count != rows) drift++;
        }
        assertEquals(0, drift, "comment_count가 실제 댓글 수와 다른 회차 수");
    }
}
