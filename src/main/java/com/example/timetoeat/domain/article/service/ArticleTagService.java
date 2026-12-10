package com.example.timetoeat.domain.article.service;

import com.example.timetoeat.domain.article.dto.response.ArticleTagResponse;
import com.example.timetoeat.domain.article.entity.Article;
import com.example.timetoeat.domain.article.entity.ArticleTag;
import com.example.timetoeat.domain.article.entity.MealLog;
import com.example.timetoeat.domain.article.entity.TagStatus;
import com.example.timetoeat.domain.article.exception.ArticleErrorCode;
import com.example.timetoeat.domain.article.repository.ArticleRepository;
import com.example.timetoeat.domain.article.repository.ArticleTagRepository;
import com.example.timetoeat.domain.article.repository.MealLogRepository;
import com.example.timetoeat.domain.article.repository.TagRef;
import com.example.timetoeat.domain.friend.service.FriendDirectory;
import com.example.timetoeat.domain.meal.service.MealStatusService;
import com.example.timetoeat.domain.member.entity.MemberEntity;
import com.example.timetoeat.global.error.exception.CustomException;
import jakarta.persistence.EntityManager;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

import java.time.Clock;
import java.time.LocalDateTime;
import java.util.List;

/**
 * 태그 수락·거절·해제·빼기.
 *
 * 태그는 처음에 PENDING 이다. 태그된 사람이 수락(ACCEPTED)해야 그 사람의 식사 기록(meal_log)·밥 상태·
 * 태그된 사진 목록·글의 함께한 친구 목록에 들어간다. 끝난 태그(DECLINED·REMOVED·WITHDRAWN)는 다시 열지 않는다.
 *
 * 잠금 순서: 글 행 → 태그 행 → 식사 기록 → 밥 상태. 글 삭제와 AI 기록 저장도 글 행을 먼저 잠그므로
 * 수락이 그 둘과 겹쳐도 차례로 처리된다(글이 먼저 지워지면 태그도 같이 지워져 404).
 *
 * 수락·거절·해제는 READ_COMMITTED 로 돈다. 반복 읽기(기본)면 잠금을 기다리기 전 첫 조회 때 스냅숏이 고정돼,
 * 그사이 AI 저장이 커밋한 글쓴이 기록을 못 보고 복사를 건너뛴다(수락됐는데 기록 없음).
 */
@Service
@RequiredArgsConstructor
@Transactional
public class ArticleTagService {

    private final ArticleRepository articleRepository;
    private final ArticleTagRepository tagRepository;
    private final MealLogRepository mealLogRepository;
    private final FriendDirectory friendDirectory;
    private final ArticleAccess articleAccess;
    private final MealStatusService mealStatusService;
    private final EntityManager em;
    private final Clock clock;

    /**
     * 글의 태그 목록. 글쓴이는 모든 태그를, 태그된 사람은 수락된 태그와 자기 태그를,
     * 나머지(글쓴이의 친구)는 수락된 태그만 본다. 글을 볼 수 없는 회원이면 404.
     */
    @Transactional(readOnly = true)
    public List<ArticleTagResponse> list(Long articleId, Long meId) {
        Article article = articleRepository.findById(articleId)
                .orElseThrow(() -> new CustomException(ArticleErrorCode.ARTICLE_NOT_FOUND));
        // 글을 볼 수 있는 사람만(글 상세와 같은 기준). 끝난 태그만 남은 친구 아닌 사람은 404.
        articleAccess.requireView(meId, article);
        List<ArticleTag> tags = tagRepository.findByArticle_Id(articleId);
        boolean author = article.isAuthoredBy(meId);
        return tags.stream()
                .filter(t -> author || t.getStatus() == TagStatus.ACCEPTED || t.isTagged(meId))
                .map(ArticleTagResponse::from)
                .toList();
    }

    /** 태그된 사람이 수락. 이미 수락했으면 그대로 200. 끝난 태그면 409. */
    @Transactional(isolation = Isolation.READ_COMMITTED)
    public ArticleTagResponse accept(Long tagId, Long meId) {
        Locked l = lockForTagged(tagId, meId);
        ArticleTag tag = l.tag();
        if (tag.getStatus() == TagStatus.ACCEPTED) return ArticleTagResponse.from(tag);
        if (tag.getStatus().isClosed()) throw new CustomException(ArticleErrorCode.TAG_CLOSED);
        // 태그한 뒤 친구가 아니게 됐으면 수락을 받지 않는다(태그할 때와 같은 친구 목록 기준)
        if (!friendDirectory.areFriends(l.article().getAuthor().getId(), meId)) {
            throw new CustomException(ArticleErrorCode.TAG_NO_LONGER_FRIEND);
        }
        LocalDateTime now = LocalDateTime.now(clock);
        tag.accept(now);

        // 글쓴이 기록이 이미 있으면(AI 인식이 끝난 뒤 수락) 같은 음식으로 내 기록을 만든다.
        // 아직 없으면 AI 저장(ArticleAiCommandService)이 수락된 태그를 보고 같이 만든다.
        Article article = l.article();
        Long authorId = article.getAuthor().getId();
        mealLogRepository.findByArticle_IdAndMember_Id(article.getId(), authorId).ifPresent(src -> {
            if (mealLogRepository.findByArticle_IdAndMember_Id(article.getId(), meId).isEmpty()) {
                mealLogRepository.save(MealLog.builder()
                        .article(article)
                        .member(em.getReference(MemberEntity.class, meId))
                        .code(src.getCode())
                        .label(src.getLabel())
                        .confidence(src.getConfidence())
                        .tsUtc(src.getTsUtc())
                        .build());
            }
        });
        // 함께 먹은 식사이므로 밥 상태도 글쓴이와 같은 식사 시각으로 맞춘다. 더 최근 기록이 있으면 그대로 둔다.
        mealStatusService.markAteIfLater(meId, LocalDateTime.of(article.getMealDate(), article.getMealTime()));
        return ArticleTagResponse.from(tag);
    }

    /** 태그된 사람이 대기 중인 태그를 거절. 이미 거절했으면 그대로 200. 수락했거나 끝난 태그면 409. */
    @Transactional(isolation = Isolation.READ_COMMITTED)
    public ArticleTagResponse reject(Long tagId, Long meId) {
        ArticleTag tag = lockForTagged(tagId, meId).tag();
        if (tag.getStatus() == TagStatus.DECLINED) return ArticleTagResponse.from(tag);
        if (tag.getStatus() == TagStatus.ACCEPTED) throw new CustomException(ArticleErrorCode.TAG_ALREADY_ACCEPTED);
        if (tag.getStatus().isClosed()) throw new CustomException(ArticleErrorCode.TAG_CLOSED);
        tag.close(TagStatus.DECLINED, LocalDateTime.now(clock));
        return ArticleTagResponse.from(tag);
    }

    /**
     * 태그 풀기(태그된 사람) 또는 빼기(글쓴이). 끝난 태그에 다시 보내도 204.
     * 수락된 태그였으면 이 글로 생긴 태그된 사람의 식사 기록만 지운다(다른 글의 기록은 그대로).
     * 밥 상태는 되돌리지 않는다(이미 지난 식사 시각이고, 다른 글이나 직접 누른 기록과 구분할 수 없다).
     */
    @Transactional(isolation = Isolation.READ_COMMITTED)
    public void remove(Long tagId, Long meId) {
        Locked l = lock(tagId, meId);
        ArticleTag tag = l.tag();
        boolean tagged = tag.isTagged(meId);
        boolean author = l.article().isAuthoredBy(meId);
        if (!tagged && !author) throw new CustomException(ArticleErrorCode.TAG_NOT_FOUND);
        if (tag.getStatus().isClosed()) return;

        boolean wasAccepted = tag.getStatus() == TagStatus.ACCEPTED;
        TagStatus closed = tagged
                ? (wasAccepted ? TagStatus.REMOVED : TagStatus.DECLINED)
                : TagStatus.WITHDRAWN;
        tag.close(closed, LocalDateTime.now(clock));
        if (wasAccepted) {
            mealLogRepository.deleteByArticleIdAndMemberId(l.article().getId(), tag.getTaggedMember().getId());
        }
    }

    private record Locked(Article article, ArticleTag tag) {}

    /** 태그된 본인만. 남의 태그면 있는지도 알리지 않게 404. */
    private Locked lockForTagged(Long tagId, Long meId) {
        Locked l = lock(tagId, meId);
        if (!l.tag().isTagged(meId)) throw new CustomException(ArticleErrorCode.TAG_NOT_FOUND);
        return l;
    }

    /**
     * 태그된 사람이나 글쓴이가 아니면 잠그기 전에 404. 아무 tagId 로 남의 글 행을 잠가
     * 좋아요·댓글을 잠깐 막는 일을 없앤다. 잠근 뒤에 부르는 쪽이 다시 확인한다.
     */
    private Locked lock(Long tagId, Long meId) {
        TagRef ref = tagRepository.findRefById(tagId)
                .filter(r -> meId.equals(r.taggedMemberId()) || meId.equals(r.authorId()))
                .orElseThrow(() -> new CustomException(ArticleErrorCode.TAG_NOT_FOUND));
        Long articleId = ref.articleId();
        // 글 행부터 잠근다. 그사이 글이 지워졌으면 태그도 같이 지워졌다.
        Article article = articleRepository.findByIdForUpdate(articleId)
                .orElseThrow(() -> new CustomException(ArticleErrorCode.TAG_NOT_FOUND));
        // 숨긴 글의 태그는 글쓴이만 다룬다. 태그된 회원에게는 글이 지워졌을 때(태그도 같이 지워짐)와 같은 404(#633)
        if (articleAccess.isHiddenFrom(meId, article)) throw new CustomException(ArticleErrorCode.TAG_NOT_FOUND);
        ArticleTag tag = tagRepository.findByIdForUpdate(tagId)
                .orElseThrow(() -> new CustomException(ArticleErrorCode.TAG_NOT_FOUND));
        return new Locked(article, tag);
    }
}
