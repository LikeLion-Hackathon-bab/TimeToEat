package com.example.timetoeat.domain.article.service;

import com.example.timetoeat.domain.article.entity.Article;
import com.example.timetoeat.domain.article.exception.ArticleErrorCode;
import com.example.timetoeat.domain.article.repository.ArticleTagRepository;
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

    /** 본인이거나 친구면 true. 친구 목록은 30명에서 잘리므로 양쪽 목록을 모두 본다. */
    public boolean canViewAuthor(Long viewerId, Long authorId) {
        if (viewerId == null || authorId == null) return false;
        if (viewerId.equals(authorId)) return true;
        return friendDirectory.friendIdsOf(viewerId).contains(authorId)
                || friendDirectory.friendIdsOf(authorId).contains(viewerId);
    }

    /** 글 목록(밥그릇)을 볼 수 없으면 403. */
    public void requireViewAuthor(Long viewerId, Long authorId) {
        if (!canViewAuthor(viewerId, authorId)) throw new CustomException(ArticleErrorCode.NO_PERMISSION);
    }

    /** 글을 볼 수 없으면 글이 없을 때와 같은 404로 답한다(번호로 글이 있는지 알아낼 수 없게). */
    public void requireView(Long viewerId, Article article) {
        if (canViewAuthor(viewerId, article.getAuthor().getId())) return;
        if (viewerId != null && tagRepository.findTaggedMemberIdsByArticleId(article.getId()).contains(viewerId)) return;
        throw new CustomException(ArticleErrorCode.ARTICLE_NOT_FOUND);
    }
}
