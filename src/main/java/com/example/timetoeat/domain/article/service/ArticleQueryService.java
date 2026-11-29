package com.example.timetoeat.domain.article.service;

import com.example.timetoeat.domain.article.dto.response.ArticleDetailResponse;
import com.example.timetoeat.domain.article.dto.response.ArticleSummaryResponse;
import com.example.timetoeat.domain.article.dto.response.CommentResponse;
import com.example.timetoeat.domain.article.entity.Article;
import com.example.timetoeat.domain.article.entity.ArticleComment;
import com.example.timetoeat.domain.article.exception.ArticleErrorCode;
import com.example.timetoeat.domain.article.repository.ArticleCommentRepository;
import com.example.timetoeat.domain.article.repository.ArticleLikeRepository;
import com.example.timetoeat.domain.article.repository.ArticleRepository;
import com.example.timetoeat.domain.article.repository.ArticleTagRepository;
import com.example.timetoeat.domain.block.service.BlockQueryService;
import com.example.timetoeat.domain.friend.service.FriendDirectory;
import com.example.timetoeat.global.error.exception.CustomException;

import lombok.RequiredArgsConstructor;

import org.springframework.data.domain.*;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;
import java.util.*;

@Service
@RequiredArgsConstructor
@Transactional(readOnly = true)
public class ArticleQueryService {

    private final ArticleRepository articleRepository;
    private final ArticleLikeRepository likeRepository;
    private final ArticleTagRepository tagRepository;
    private final ArticleCommentRepository articleCommentRepository;
    private final FriendDirectory friendDirectory;
    private final BlockQueryService blockQuery;

    // 로그인 필수
    private static Long requireLogin(Long meId) {
        if (meId == null) throw new CustomException(ArticleErrorCode.UNAUTHENTICATED);
        return meId;
    }

    public Page<ArticleSummaryResponse> getHomeFeed(Long meId, Pageable pageable, LocalDateTime now) {

        Long loginId = requireLogin(meId);

        var threshold = now.minusHours(24);
        var sorted = PageRequest.of(pageable.getPageNumber(), pageable.getPageSize(),
                Sort.by(Sort.Order.desc("createdAt"), Sort.Order.desc("id")));

        // F09: 내 글 + 친구 글만. 친구는 친구 목록 화면과 같은 출처(FriendDirectory)라 목록에 보이는 사람의 글만 보인다.
        Set<Long> authors = new HashSet<>(friendDirectory.friendIdsOf(loginId));
        authors.add(loginId);

        Page<Article> page = articleRepository.findByAuthor_IdInAndCreatedAtGreaterThanEqualAndHiddenAtIsNull(authors, threshold, sorted);

        return mapToSummaryPage(loginId, page);
    }

    public Page<ArticleSummaryResponse> getUserFeed(Long targetMemberId, Long meId, Pageable pageable) {

        Long loginId = requireLogin(meId);

        var sorted = PageRequest.of(pageable.getPageNumber(), pageable.getPageSize(),
                Sort.by(Sort.Order.desc("createdAt"), Sort.Order.desc("id")));

        // 차단 관계면 서로의 글 목록을 보여 주지 않는다(빈 목록).
        if (blockQuery.isBlockedEitherWay(loginId, targetMemberId)) {
            return new PageImpl<>(List.of(), sorted, 0);
        }
        Page<Article> page = articleRepository.findByAuthor_IdAndHiddenAtIsNull(targetMemberId, sorted);

        return mapToSummaryPage(loginId, page);
    }

    private Page<ArticleSummaryResponse> mapToSummaryPage(Long meId, Page<Article> page) {
        var ids = page.map(Article::getId).getContent();
        if (ids.isEmpty()) {
            return new PageImpl<>(List.of(), page.getPageable(), page.getTotalElements());
        }

        // 비로그인 가드
        Set<Long> liked = (meId == null)
                ? Set.of()
                : new HashSet<>(likeRepository.findLikedArticleIdsByMember(meId, ids));

        Map<Long, List<Long>> tagMap = new HashMap<>();
        for (Object[] row : tagRepository.findTaggedMemberIdsByArticleIds(ids)) {
            Long articleId = (Long) row[0];
            Long memberId  = (Long) row[1];
            tagMap.computeIfAbsent(articleId, k -> new ArrayList<>()).add(memberId);
        }

        List<ArticleSummaryResponse> list = new ArrayList<>(page.getNumberOfElements());
        for (Article a : page.getContent()) {
            list.add(ArticleSummaryResponse.from(
                    a,
                    liked.contains(a.getId()),
                    tagMap.getOrDefault(a.getId(), List.of())
            ));
        }
        return new PageImpl<>(list, page.getPageable(), page.getTotalElements());
    }

    public ArticleDetailResponse getDetail(Long articleId, Long meId) {

        Long loginId = requireLogin(meId);

        Article a = articleRepository.findById(articleId)
                .orElseThrow(() -> new CustomException(ArticleErrorCode.ARTICLE_NOT_FOUND));
        if (a.isHidden() || blockQuery.isBlockedEitherWay(loginId, a.getAuthor().getId())) {
            throw new CustomException(ArticleErrorCode.ARTICLE_NOT_FOUND); // 숨긴 글, 차단 관계면 글이 없는 것처럼
        }

        boolean likedByMe = likeRepository.existsByArticle_IdAndMember_Id(articleId, loginId);

        return ArticleDetailResponse.from(a, likedByMe, tagRepository.findTaggedMemberIdsByArticleId(articleId));
    }

    /** 댓글 + 대댓글. 차단 관계(어느 쪽이든)인 회원의 댓글은 빼고, 그 댓글에 달린 답글도 같이 뺀다. */
    public List<CommentResponse> getCommentsFlat(Long articleId, Long meId) {

        Long authorId = articleRepository.findAuthorIdById(articleId)
                .orElseThrow(() -> new CustomException(ArticleErrorCode.ARTICLE_NOT_FOUND));
        Set<Long> blocked = blockQuery.blockedEitherWay(meId);
        if (blocked.contains(authorId)) {
            throw new CustomException(ArticleErrorCode.ARTICLE_NOT_FOUND); // 차단 관계면 글이 없는 것처럼
        }

        // 루트 댓글 한 번에
        List<ArticleComment> roots =
                articleCommentRepository.findByArticle_IdAndParentCommentIsNullOrderByIdAsc(articleId).stream()
                        .filter(c -> !c.isHidden() && !blocked.contains(c.getAuthor().getId()))
                        .toList();
        if (roots.isEmpty()) return List.of();

        // 루트들의 id 모아 대댓글을 한 번에
        List<Long> parentIds = roots.stream().map(ArticleComment::getId).toList();
        List<ArticleComment> replies =
                articleCommentRepository.findByParentComment_IdInOrderByIdAsc(parentIds);

        // parentId -> 대댓글들 맵 구성
        Map<Long, List<ArticleComment>> repliesByParent = new HashMap<>();
        for (ArticleComment r : replies) {
            if (r.isHidden() || blocked.contains(r.getAuthor().getId())) continue;
            Long pid = r.getParentComment().getId();
            repliesByParent.computeIfAbsent(pid, k -> new ArrayList<>()).add(r);
        }

        List<CommentResponse> result = new ArrayList<>(roots.size() + replies.size());
        for (ArticleComment root : roots) {
            result.add(CommentResponse.from(root));
            List<ArticleComment> children = repliesByParent.get(root.getId());
            if (children != null) {
                for (ArticleComment child : children) {
                    result.add(CommentResponse.from(child));
                }
            }
        }
        return result;
    }
}
