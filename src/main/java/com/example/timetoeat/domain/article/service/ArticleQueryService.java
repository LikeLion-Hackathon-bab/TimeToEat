package com.example.timetoeat.domain.article.service;

import com.example.timetoeat.domain.article.dto.response.ArticleDetailResponse;
import com.example.timetoeat.domain.article.dto.response.ArticleSummaryResponse;
import com.example.timetoeat.domain.article.dto.response.CommentResponse;
import com.example.timetoeat.domain.article.entity.Article;
import com.example.timetoeat.domain.article.entity.ArticleComment;
import com.example.timetoeat.domain.article.entity.ArticleVisibility;
import com.example.timetoeat.domain.article.exception.ArticleErrorCode;
import com.example.timetoeat.domain.article.repository.ArticleCommentRepository;
import com.example.timetoeat.domain.article.repository.ArticleFeedHideRepository;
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

import java.time.LocalDate;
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
    private final ArticleAccess articleAccess;
    private final ArticleFeedHideRepository feedHideRepository;

    // 로그인 필수
    /**
     * 운영자가 숨긴 글은 없는 글처럼 404 로 답한다.
     * 글쓴이에게만 ARTICLE_HIDDEN 코드로 숨김 사실을 알려 이의 제기로 이어지게 한다.
     * 다른 회원에게는 ARTICLE_NOT_FOUND 그대로 둔다(숨김 여부를 남에게 알리지 않는다).
     */
    private static void requireNotHidden(Article article, Long loginId) {
        if (!article.isHidden()) return;
        if (article.isAuthoredBy(loginId)) throw new CustomException(ArticleErrorCode.ARTICLE_HIDDEN);
        throw new CustomException(ArticleErrorCode.ARTICLE_NOT_FOUND);
    }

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

        Page<Article> page = articleRepository.findHomeFeed(loginId, authors, threshold, now, sorted);

        return mapToSummaryPage(loginId, page);
    }

    public Page<ArticleSummaryResponse> getUserFeed(Long targetMemberId, Long meId, Pageable pageable) {

        Long loginId = requireLogin(meId);
        articleAccess.requireViewAuthor(loginId, targetMemberId); // 차단 관계는 친구가 아니므로 여기서 403

        var sorted = PageRequest.of(pageable.getPageNumber(), pageable.getPageSize(),
                Sort.by(Sort.Order.desc("createdAt"), Sort.Order.desc("id")));

        // 내 밥그릇은 모든 글, 친구 밥그릇은 친구 공개 글만(#347). 관리자가 숨긴 글은 둘 다 뺀다
        Page<Article> page = loginId.equals(targetMemberId)
                ? articleRepository.findByAuthor_IdAndHiddenAtIsNull(targetMemberId, sorted)
                : articleRepository.findByAuthor_IdAndVisibilityAndHiddenAtIsNull(targetMemberId, ArticleVisibility.FRIENDS, sorted);

        return mapToSummaryPage(loginId, page);
    }

    /**
     * 내 식사 목록(#357). tagged=false 면 내가 쓴 글, true 면 내가 태그된 남의 글.
     * from/to 가 null 이면 기간 제한 없음(meal_date 기준, 양끝 포함). 응답 모양은 getUserFeed 와 같다.
     */
    public Page<ArticleSummaryResponse> getMyFeed(Long meId, boolean tagged, LocalDate from, LocalDate to, Pageable pageable) {

        Long loginId = requireLogin(meId);

        var sorted = PageRequest.of(pageable.getPageNumber(), pageable.getPageSize(),
                Sort.by(Sort.Order.desc("createdAt"), Sort.Order.desc("id")));

        Page<Article> page;
        if (tagged) {
            page = articleRepository.findTaggedArticles(loginId, from, to, sorted);
        } else if (from == null) {
            page = articleRepository.findByAuthor_IdAndHiddenAtIsNull(loginId, sorted); // 숨긴 글은 내 목록에서도 뺀다
        } else {
            page = articleRepository.findByAuthor_IdAndMealDateBetweenAndHiddenAtIsNull(loginId, from, to, sorted);
        }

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
        requireNotHidden(a, loginId);
        articleAccess.requireView(loginId, a); // 친구·태그 여부와 차단 관계를 함께 본다

        boolean likedByMe = likeRepository.existsByArticle_IdAndMember_Id(articleId, loginId);

        boolean hidden = feedHideRepository.existsByMember_IdAndArticle_Id(loginId, articleId);
        List<Long> editTags = a.getAuthor().getId().equals(loginId)
                ? tagRepository.findOpenTaggedMemberIdsByArticleId(articleId) : null;
        return ArticleDetailResponse.from(a, likedByMe, tagRepository.findTaggedMemberIdsByArticleId(articleId), hidden, editTags);
    }

    /** 댓글 + 대댓글. 차단 관계(어느 쪽이든)인 회원의 댓글은 빼고, 그 댓글에 달린 답글도 같이 뺀다. */
    public List<CommentResponse> getCommentsFlat(Long articleId, Long meId) {

        Long loginId = requireLogin(meId);
        Article article = articleRepository.findById(articleId)
                .orElseThrow(() -> new CustomException(ArticleErrorCode.ARTICLE_NOT_FOUND));
        requireNotHidden(article, loginId);
        articleAccess.requireView(loginId, article); // 친구·태그 여부와 차단 관계를 함께 본다
        Set<Long> blocked = blockQuery.blockedEitherWay(loginId);

        // 한 번에 읽어 원댓글별로 묶는다. 답글의 답글처럼 깊게 저장된 글도 원댓글 아래에 넣는다.
        List<ArticleComment> all = articleCommentRepository.findByArticle_IdOrderByIdAsc(articleId);
        if (all.isEmpty()) return List.of();

        Map<Long, Long> parentOf = new HashMap<>();
        for (ArticleComment c : all) {
            if (c.getParentComment() != null) parentOf.put(c.getId(), c.getParentComment().getId());
        }
        List<ArticleComment> roots = new ArrayList<>();
        Map<Long, List<ArticleComment>> repliesByRoot = new HashMap<>();
        // 관리자가 숨긴 댓글, 차단 관계인 회원이 쓴 댓글과, 그 댓글 아래(어느 깊이든)에 달린 답글은 뺀다
        Set<Long> hiddenIds = new HashSet<>();
        for (ArticleComment c : all) {
            if (c.isHidden() || blocked.contains(c.getAuthor().getId())) hiddenIds.add(c.getId());
        }
        for (ArticleComment c : all) {
            Long rootId = c.getId();
            boolean hidden = hiddenIds.contains(rootId);
            for (int hop = 0; parentOf.containsKey(rootId) && hop < all.size(); hop++) {
                rootId = parentOf.get(rootId);
                if (hiddenIds.contains(rootId)) hidden = true;
            }
            if (hidden) continue;
            if (rootId.equals(c.getId())) roots.add(c);
            else repliesByRoot.computeIfAbsent(rootId, k -> new ArrayList<>()).add(c);
        }

        List<CommentResponse> result = new ArrayList<>(all.size());
        for (ArticleComment root : roots) {
            result.add(CommentResponse.from(root, null));
            for (ArticleComment child : repliesByRoot.getOrDefault(root.getId(), List.of())) {
                result.add(CommentResponse.from(child, root.getId()));
            }
        }
        return result;
    }
}
