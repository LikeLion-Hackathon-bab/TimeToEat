package com.example.timetoeat.domain.article.service;

import com.example.timetoeat.domain.article.entity.Article;
import com.example.timetoeat.domain.article.exception.ArticleErrorCode;
import com.example.timetoeat.domain.article.repository.ArticleRepository;
import com.example.timetoeat.domain.article.repository.ArticleTagRepository;
import com.example.timetoeat.domain.block.service.BlockQueryService;
import com.example.timetoeat.domain.friend.service.FriendDirectory;
import com.example.timetoeat.global.error.exception.CustomException;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

/**
 * 식사 인증 글을 누가 볼 수 있는지 한곳에서 정한다.
 * 홈 피드가 내 글과 친구 글만 보여 주므로, 글 번호로 직접 부를 때도 같은 기준을 쓴다.
 */
@Component
@RequiredArgsConstructor
public class ArticleAccess {

    private final FriendDirectory friendDirectory;
    private final ArticleTagRepository tagRepository;
    private final ArticleRepository articleRepository;
    private final BlockQueryService blockQuery;

    /** 본인이거나 친구면 true. 차단 관계는 친구로 보지 않으므로 false. */
    public boolean canViewAuthor(Long viewerId, Long authorId) {
        if (viewerId == null || authorId == null) return false;
        if (viewerId.equals(authorId)) return true;
        return friendDirectory.areFriends(viewerId, authorId);
    }

    /** 글 목록(밥그릇)을 볼 수 없으면 403. */
    public void requireViewAuthor(Long viewerId, Long authorId) {
        if (!canViewAuthor(viewerId, authorId)) throw new CustomException(ArticleErrorCode.NO_PERMISSION);
    }

    /**
     * 좋아요·댓글처럼 글 행을 잠그는 요청은 잠그기 전에 이것으로 먼저 확인한다.
     * 볼 수 없는 회원이 잠금을 잡고 기다리게 하지 않는다. 글쓴이는 바뀌지 않으므로 잠금 없이 읽어도 된다.
     */
    public void requireView(Long viewerId, Long articleId) {
        Article article = articleRepository.findById(articleId)
                .orElseThrow(() -> new CustomException(ArticleErrorCode.ARTICLE_NOT_FOUND));
        requireView(viewerId, article);
    }

    /**
     * 글을 볼 수 없으면 글이 없을 때와 같은 404로 답한다(번호로 글이 있는지 알아낼 수 없게).
     * 차단 관계(어느 쪽이 했든)면 태그된 회원이어도 볼 수 없다.
     */
    public void requireView(Long viewerId, Article article) {
        if (!canView(viewerId, article)) throw new CustomException(ArticleErrorCode.ARTICLE_NOT_FOUND);
    }

    /**
     * 관리자가 숨긴 글을 이 회원에게 지운 글처럼 다뤄야 하는지. 숨김 판정은 여기 한 곳에서만 한다.
     * 글쓴이에게는 숨김을 알리고(#629), 다른 회원에게는 글이 있다는 것도 알리지 않는다(#633).
     * 숨긴 글과 지운 글의 응답이 다르면 친구가 "운영자가 숨겼다"를 알아낼 수 있다.
     */
    public boolean isHiddenFrom(Long viewerId, Article article) {
        return article.isHidden() && !article.isAuthoredBy(viewerId);
    }

    /** 글 번호로 확인한다. 없는 글이면 false(지운 글은 부르는 쪽이 따로 404 로 답한다). */
    public boolean isHiddenFrom(Long viewerId, Long articleId) {
        return articleRepository.findById(articleId).map(a -> isHiddenFrom(viewerId, a)).orElse(false);
    }

    /**
     * 글 상세·댓글 목록용. 글쓴이에게는 숨긴 글을 ARTICLE_HIDDEN(404)으로 알려 이의 제기로 이어지게 한다(#629).
     * 다른 회원에게는 requireView 와 같다(숨긴 글이면 없는 글과 같은 404).
     */
    public void requireViewNoticingHidden(Long viewerId, Article article) {
        if (article.isHidden() && article.isAuthoredBy(viewerId)) {
            throw new CustomException(ArticleErrorCode.ARTICLE_HIDDEN);
        }
        requireView(viewerId, article);
    }

    /**
     * 글쓴이만 하는 일(지우기·공개 범위·메뉴 후보 보기). 볼 수 없는 글(숨긴 글 포함)은 없는 글과 같은 404,
     * 보이지만 남의 글이면 403. 글쓴이는 숨긴 글도 지우거나 나만 보기로 돌릴 수 있다.
     * 글 내용을 바꾸는 일은 requireAuthorCanChange 를 쓴다.
     */
    public void requireAuthor(Long viewerId, Article article) {
        if (article.isAuthoredBy(viewerId)) return;
        requireView(viewerId, article);
        throw new CustomException(ArticleErrorCode.NO_PERMISSION);
    }

    /**
     * 글쓴이가 글 내용(사진·끼니·식당·태그·고른 메뉴)을 바꾸는 일. requireAuthor 에 더해, 숨긴 글이면
     * 글쓴이에게도 ARTICLE_HIDDEN(404)으로 막는다. 숨긴 댓글 고치기를 막는 것과 같은 이유다:
     * 숨긴 뒤 내용을 바꾸면 관리자가 보는 글이 숨길 때와 달라져 복구·이의 제기 판단이 흐려진다.
     * 숨김을 풀면 다시 고칠 수 있다. 글 행을 잠근 뒤에 한 번 더 불러야 잠그는 사이 숨긴 경우도 막는다.
     */
    public void requireAuthorCanChange(Long viewerId, Article article) {
        requireAuthor(viewerId, article);
        if (article.isHidden()) throw new CustomException(ArticleErrorCode.ARTICLE_HIDDEN);
    }

    /**
     * 글에 반응하는 일(좋아요·좋아요 취소, 댓글·답글 달기, 내 댓글 고치기). 글 행을 잠그기 전에 부른다.
     * 볼 수 없는 글은 없는 글과 같은 404, 숨긴 글이면 글쓴이에게도 ARTICLE_HIDDEN(404)으로 막는다.
     * 글 고치기를 막는 것(requireAuthorCanChange)과 같은 이유다: 숨긴 뒤에 댓글이 늘거나 바뀌면 관리자가 숨길 때 본 글과
     * 달라진다. 글쓴이에게 댓글 목록은 ARTICLE_HIDDEN 으로 닫혀 있으니 쓰기도 같은 코드로 맞춘다.
     * 지우기(내 댓글, 글)는 노출을 줄이기만 하므로 막지 않는다.
     */
    public void requireCanReact(Long viewerId, Article article) {
        requireViewNoticingHidden(viewerId, article);
    }

    /**
     * 글 행을 잠근 뒤 숨김만 다시 본다(잠금을 기다리는 사이 관리자가 숨겼을 수 있다. 숨기기도 글 행을 잠근다).
     * 볼 수 있는지는 잠그기 전에 requireCanReact 로 봤다. 응답 코드는 requireCanReact 와 같다.
     */
    public void requireNotHiddenAfterLock(Long viewerId, Article article) {
        if (!article.isHidden()) return;
        throw new CustomException(article.isAuthoredBy(viewerId)
                ? ArticleErrorCode.ARTICLE_HIDDEN : ArticleErrorCode.ARTICLE_NOT_FOUND);
    }

    /** 글을 볼 수 있는지. 알림처럼 받는 사람이 글을 볼 수 있을 때만 보내야 하는 곳에서도 쓴다. */
    public boolean canView(Long viewerId, Article article) {
        if (viewerId == null) return false;
        // 숨긴 글은 글쓴이만 본다. 친구·태그된 회원에게는 지운 글과 같다(#633).
        if (isHiddenFrom(viewerId, article)) return false;
        Long authorId = article.getAuthor().getId();
        // 나만 보기 글은 글쓴이만 본다. 태그된 친구도 못 본다(#347).
        if (article.isPrivate()) return viewerId.equals(authorId);
        // 차단 관계(어느 쪽이든)면 태그돼 있어도 못 본다.
        if (blockQuery.isBlockedEitherWay(viewerId, authorId)) return false;
        if (canViewAuthor(viewerId, authorId)) return true;
        // 대기 중인 태그도 연다(수락하려면 글을 봐야 함). 거절·해제·빼기로 끝난 태그로는 열지 않는다(#350).
        return tagRepository.isOpenlyTagged(article.getId(), viewerId);
    }
}
