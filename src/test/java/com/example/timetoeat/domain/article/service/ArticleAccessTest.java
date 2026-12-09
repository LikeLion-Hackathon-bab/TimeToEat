package com.example.timetoeat.domain.article.service;

import com.example.timetoeat.domain.article.entity.Article;
import com.example.timetoeat.domain.article.exception.ArticleErrorCode;
import com.example.timetoeat.domain.article.repository.ArticleRepository;
import com.example.timetoeat.domain.article.repository.ArticleTagRepository;
import com.example.timetoeat.domain.block.service.BlockQueryService;
import com.example.timetoeat.domain.friend.service.FriendDirectory;
import com.example.timetoeat.domain.member.entity.MemberEntity;
import com.example.timetoeat.global.error.exception.CustomException;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/** 식사 인증 글은 작성자, 작성자의 친구, 태그된 사람만 본다. 홈 피드와 같은 기준이다. */
class ArticleAccessTest {
    private static final long AUTHOR = 1L, FRIEND = 2L, STRANGER = 3L, TAGGED = 4L;

    private final FriendDirectory friends = mock(FriendDirectory.class);
    private final ArticleTagRepository tags = mock(ArticleTagRepository.class);
    private final ArticleRepository articles = mock(ArticleRepository.class);
    private final BlockQueryService blocks = mock(BlockQueryService.class);
    private final ArticleAccess access = new ArticleAccess(friends, tags, articles, blocks);

    private Article article() {
        Article a = mock(Article.class);
        when(a.getId()).thenReturn(10L);
        when(a.getAuthor()).thenReturn(MemberEntity.builder().id(AUTHOR).build());
        when(friends.areFriends(FRIEND, AUTHOR)).thenReturn(true);
        when(articles.findById(10L)).thenReturn(Optional.of(a));
        when(tags.isOpenlyTagged(10L, TAGGED)).thenReturn(true);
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
    void 글_번호로_확인해도_같은_기준이다() {
        article();
        assertDoesNotThrow(() -> access.requireView(FRIEND, 10L));
        assertThrows(CustomException.class, () -> access.requireView(STRANGER, 10L));
        CustomException e = assertThrows(CustomException.class, () -> access.requireView(FRIEND, 99L));
        assertEquals(ArticleErrorCode.ARTICLE_NOT_FOUND, e.getBaseError());
    }

    @Test
    void 차단_관계면_태그된_사람도_못_본다() {
        Article a = article();
        when(blocks.isBlockedEitherWay(TAGGED, AUTHOR)).thenReturn(true);
        CustomException e = assertThrows(CustomException.class, () -> access.requireView(TAGGED, a));
        assertEquals(ArticleErrorCode.ARTICLE_NOT_FOUND, e.getBaseError());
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
    void 나만_보기_글은_작성자만_본다() {
        Article a = article();
        when(a.isPrivate()).thenReturn(true);
        assertDoesNotThrow(() -> access.requireView(AUTHOR, a));
        for (long who : new long[]{FRIEND, TAGGED, STRANGER}) {
            CustomException e = assertThrows(CustomException.class, () -> access.requireView(who, a));
            assertEquals(ArticleErrorCode.ARTICLE_NOT_FOUND, e.getBaseError());
        }
    }

    @Test
    void 친구가_아닌_회원의_글_목록은_권한_없음() {
        article();
        CustomException e = assertThrows(CustomException.class, () -> access.requireViewAuthor(STRANGER, AUTHOR));
        assertEquals(ArticleErrorCode.NO_PERMISSION, e.getBaseError());
        assertDoesNotThrow(() -> access.requireViewAuthor(FRIEND, AUTHOR));
        assertDoesNotThrow(() -> access.requireViewAuthor(AUTHOR, AUTHOR));
    }

    private Article hidden() {
        Article a = article();
        when(a.isHidden()).thenReturn(true);
        when(a.isAuthoredBy(AUTHOR)).thenReturn(true);
        return a;
    }

    @Test
    void 숨긴_글은_글쓴이_말고는_없는_글과_같다() {
        Article a = hidden();
        for (long who : new long[]{FRIEND, TAGGED, STRANGER}) {
            assertTrue(access.isHiddenFrom(who, a));
            CustomException e = assertThrows(CustomException.class, () -> access.requireView(who, a));
            assertEquals(ArticleErrorCode.ARTICLE_NOT_FOUND, e.getBaseError());
            e = assertThrows(CustomException.class, () -> access.requireViewNoticingHidden(who, a));
            assertEquals(ArticleErrorCode.ARTICLE_NOT_FOUND, e.getBaseError());
            // 보이는 글이면 403 이던 글쓴이 전용 동작도 숨긴 글이면 404
            e = assertThrows(CustomException.class, () -> access.requireAuthor(who, a));
            assertEquals(ArticleErrorCode.ARTICLE_NOT_FOUND, e.getBaseError());
        }
        assertTrue(access.isHiddenFrom(FRIEND, 10L));
        assertFalse(access.isHiddenFrom(FRIEND, 99L)); // 없는 글은 부르는 쪽이 404
    }

    @Test
    void 숨긴_글도_글쓴이는_그대로_다루고_상세에서만_숨김을_안다() {
        Article a = hidden();
        assertFalse(access.isHiddenFrom(AUTHOR, a));
        assertDoesNotThrow(() -> access.requireView(AUTHOR, a));
        assertDoesNotThrow(() -> access.requireAuthor(AUTHOR, a));
        CustomException e = assertThrows(CustomException.class, () -> access.requireViewNoticingHidden(AUTHOR, a));
        assertEquals(ArticleErrorCode.ARTICLE_HIDDEN, e.getBaseError());
    }

    @Test
    void 숨긴_글은_글쓴이도_내용을_바꾸지_못한다() {
        Article a = hidden();
        CustomException e = assertThrows(CustomException.class, () -> access.requireAuthorCanChange(AUTHOR, a));
        assertEquals(ArticleErrorCode.ARTICLE_HIDDEN, e.getBaseError());
        // 다른 회원에게는 지금처럼 없는 글과 같은 404
        for (long who : new long[]{FRIEND, TAGGED, STRANGER}) {
            e = assertThrows(CustomException.class, () -> access.requireAuthorCanChange(who, a));
            assertEquals(ArticleErrorCode.ARTICLE_NOT_FOUND, e.getBaseError());
        }
    }

    @Test
    void 보이는_내_글은_내용을_바꾸고_남의_글은_403() {
        Article a = article();
        when(a.isAuthoredBy(AUTHOR)).thenReturn(true);
        assertDoesNotThrow(() -> access.requireAuthorCanChange(AUTHOR, a));
        CustomException e = assertThrows(CustomException.class, () -> access.requireAuthorCanChange(FRIEND, a));
        assertEquals(ArticleErrorCode.NO_PERMISSION, e.getBaseError());
    }

    @Test
    void 글쓴이_전용_동작은_보이는_남의_글이면_403_볼_수_없으면_404() {
        Article a = article();
        CustomException e = assertThrows(CustomException.class, () -> access.requireAuthor(FRIEND, a));
        assertEquals(ArticleErrorCode.NO_PERMISSION, e.getBaseError());
        e = assertThrows(CustomException.class, () -> access.requireAuthor(STRANGER, a));
        assertEquals(ArticleErrorCode.ARTICLE_NOT_FOUND, e.getBaseError());
    }
    @Test
    void 숨긴_글에는_글쓴이도_반응하지_못한다() {
        Article a = hidden();
        CustomException e = assertThrows(CustomException.class, () -> access.requireCanReact(AUTHOR, a));
        assertEquals(ArticleErrorCode.ARTICLE_HIDDEN, e.getBaseError());
        e = assertThrows(CustomException.class, () -> access.requireNotHiddenAfterLock(AUTHOR, a));
        assertEquals(ArticleErrorCode.ARTICLE_HIDDEN, e.getBaseError());
        for (long who : new long[]{FRIEND, TAGGED, STRANGER}) {
            e = assertThrows(CustomException.class, () -> access.requireCanReact(who, a));
            assertEquals(ArticleErrorCode.ARTICLE_NOT_FOUND, e.getBaseError());
            e = assertThrows(CustomException.class, () -> access.requireNotHiddenAfterLock(who, a));
            assertEquals(ArticleErrorCode.ARTICLE_NOT_FOUND, e.getBaseError());
        }
    }

    @Test
    void 보이는_글에는_볼_수_있는_회원만_반응한다() {
        Article a = article();
        when(a.isAuthoredBy(AUTHOR)).thenReturn(true);
        for (long who : new long[]{AUTHOR, FRIEND, TAGGED}) {
            assertDoesNotThrow(() -> access.requireCanReact(who, a));
            assertDoesNotThrow(() -> access.requireNotHiddenAfterLock(who, a));
        }
        CustomException e = assertThrows(CustomException.class, () -> access.requireCanReact(STRANGER, a));
        assertEquals(ArticleErrorCode.ARTICLE_NOT_FOUND, e.getBaseError());
    }
}
