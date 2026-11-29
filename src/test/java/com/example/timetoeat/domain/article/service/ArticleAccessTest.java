package com.example.timetoeat.domain.article.service;

import com.example.timetoeat.domain.article.entity.Article;
import com.example.timetoeat.domain.article.exception.ArticleErrorCode;
import com.example.timetoeat.domain.article.repository.ArticleTagRepository;
import com.example.timetoeat.domain.friend.service.FriendDirectory;
import com.example.timetoeat.domain.member.entity.MemberEntity;
import com.example.timetoeat.global.error.exception.CustomException;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/** 식사 인증 글은 작성자, 작성자의 친구, 태그된 사람만 본다. 홈 피드와 같은 기준이다. */
class ArticleAccessTest {
    private static final long AUTHOR = 1L, FRIEND = 2L, STRANGER = 3L, TAGGED = 4L;

    private final FriendDirectory friends = mock(FriendDirectory.class);
    private final ArticleTagRepository tags = mock(ArticleTagRepository.class);
    private final ArticleAccess access = new ArticleAccess(friends, tags);

    private Article article() {
        Article a = mock(Article.class);
        when(a.getId()).thenReturn(10L);
        when(a.getAuthor()).thenReturn(MemberEntity.builder().id(AUTHOR).build());
        when(friends.friendIdsOf(FRIEND)).thenReturn(List.of(AUTHOR));
        when(friends.friendIdsOf(AUTHOR)).thenReturn(List.of(FRIEND));
        when(friends.friendIdsOf(STRANGER)).thenReturn(List.of());
        when(friends.friendIdsOf(TAGGED)).thenReturn(List.of());
        when(tags.findTaggedMemberIdsByArticleId(10L)).thenReturn(List.of(TAGGED));
        return a;
    }

    @Test
    void 작성자는_자기_글을_본다() {
        assertDoesNotThrow(() -> access.requireView(AUTHOR, article()));
    }

    @Test
    void 친구는_글을_본다() {
        assertDoesNotThrow(() -> access.requireView(FRIEND, article()));
    }

    @Test
    void 내_친구_목록에는_없어도_작성자의_친구_목록에_있으면_본다() {
        Article a = article();
        when(friends.friendIdsOf(FRIEND)).thenReturn(List.of());
        assertDoesNotThrow(() -> access.requireView(FRIEND, a));
    }

    @Test
    void 태그된_사람은_글을_본다() {
        assertDoesNotThrow(() -> access.requireView(TAGGED, article()));
    }

    @Test
    void 친구가_아니면_글이_없는_것처럼_답한다() {
        CustomException e = assertThrows(CustomException.class, () -> access.requireView(STRANGER, article()));
        assertEquals(ArticleErrorCode.ARTICLE_NOT_FOUND, e.getBaseError());
    }

    @Test
    void 친구가_아닌_회원의_글_목록은_권한_없음() {
        article();
        CustomException e = assertThrows(CustomException.class, () -> access.requireViewAuthor(STRANGER, AUTHOR));
        assertEquals(ArticleErrorCode.NO_PERMISSION, e.getBaseError());
        assertDoesNotThrow(() -> access.requireViewAuthor(FRIEND, AUTHOR));
        assertDoesNotThrow(() -> access.requireViewAuthor(AUTHOR, AUTHOR));
    }
}
