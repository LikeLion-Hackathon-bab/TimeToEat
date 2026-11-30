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

    /** 글을 볼 수 있는지. 알림처럼 받는 사람이 글을 볼 수 있을 때만 보내야 하는 곳에서도 쓴다. */
    public boolean canView(Long viewerId, Article article) {
        if (viewerId == null) return false;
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
