package com.example.timetoeat.domain.article.service;

import com.example.timetoeat.domain.article.dto.request.UpdateArticleRequest;
import com.example.timetoeat.domain.article.dto.response.ArticleEditResponse;
import com.example.timetoeat.domain.article.entity.*;
import com.example.timetoeat.domain.article.event.ArticleEditedEvent;
import com.example.timetoeat.domain.article.exception.ArticleErrorCode;
import com.example.timetoeat.domain.article.repository.ArticleRepository;
import com.example.timetoeat.domain.article.repository.ArticleTagRepository;
import com.example.timetoeat.domain.article.repository.MealLogRepository;
import com.example.timetoeat.domain.article.repository.MealSuggestionRepository;
import com.example.timetoeat.domain.friend.service.FriendDirectory;
import com.example.timetoeat.domain.member.entity.MemberEntity;
import com.example.timetoeat.domain.member.repository.MemberJpaRepository;
import com.example.timetoeat.global.error.GlobalErrorCode;
import com.example.timetoeat.global.error.exception.CustomException;
import jakarta.persistence.EntityManager;
import lombok.RequiredArgsConstructor;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

import java.time.Clock;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.time.ZoneId;
import java.util.*;

/**
 * 식사 인증 글 고치기(#423). 글쓴이만 사진·끼니·식당·태그를 바꾼다. 좋아요·댓글은 그대로 둔다.
 *
 * <ul>
 *   <li>version 이 지금 값과 다르면 409. 다른 기기에서 먼저 고친 것을 조용히 덮지 않는다.</li>
 *   <li>사진과 끼니는 올린 뒤 24시간(홈에 보이는 동안) 안에만 바꾼다. 둘은 식사 기록·메뉴 인식·밥 상태의 근거라서
 *       지난 식사를 나중에 다른 식사로 바꾸지 못하게 한다. 식당·태그는 언제든 고친다.</li>
 *   <li>사진을 바꾸면 옛 사진의 후보·고른 메뉴·식사 기록을 지우고 커밋 뒤 새 사진으로 인식을 다시 돌린다.
 *       옛 사진 인식이 늦게 끝나도 MealSuggestionService 가 사진 주소를 비교해 버린다.</li>
 *   <li>끼니를 바꾸면 이 글로 남은 식사 기록 시각도 바꾼다. 올린 시각보다 늦게 잡지 않는다(#300 규칙과 같음).
 *       밥 상태는 되돌리지 않는다(태그 해제와 같은 이유: 다른 글·직접 누른 기록과 구분할 수 없다).</li>
 *   <li>태그: 새로 넣으면 대기(PENDING)와 알림, 빼면 WITHDRAWN(수락했던 사람의 이 글 기록은 지움),
 *       글쓴이가 뺐던 사람은 다시 넣을 수 있고, 거절하거나 스스로 푼 사람은 409.</li>
 * </ul>
 *
 * 잠금 순서는 인식 저장·메뉴 고르기와 같게 후보 행 → 글 행. 사진을 바꿀 때만 후보 행을 잠근다.
 * 태그 수락은 글 행을 먼저 잠그므로 고치기와 겹쳐도 차례로 돈다.
 * READ_COMMITTED: 잠금을 기다리는 사이 커밋된 태그 수락·인식 저장을 잠근 뒤 조회에서 보게 한다.
 */
@Service
@RequiredArgsConstructor
public class ArticleEditService {

    private static final ZoneId KST = ZoneId.of("Asia/Seoul");

    private final ArticleRepository articleRepository;
    private final ArticleTagRepository tagRepository;
    private final MealLogRepository mealLogRepository;
    private final MealSuggestionRepository suggestionRepository;
    private final MemberJpaRepository memberRepository;
    private final FriendDirectory friendDirectory;
    private final ArticleCommandService articleCommandService;
    private final EntityManager em;
    private final ApplicationEventPublisher events;
    private final Clock clock;

    @Transactional(isolation = Isolation.READ_COMMITTED)
    public ArticleEditResponse edit(Long articleId, Long meId, UpdateArticleRequest req) {
        // 잠그기 전에 글쓴이인지 본다. 남의 글 id 로 글 행을 잠가 좋아요·댓글을 막지 못하게 한다.
        Article peek = articleRepository.findById(articleId)
                .orElseThrow(() -> new CustomException(ArticleErrorCode.ARTICLE_NOT_FOUND));
        if (!peek.isAuthoredBy(meId)) throw new CustomException(ArticleErrorCode.NO_PERMISSION);
        boolean photoWanted = !Objects.equals(peek.getImageUrl(), req.getImageUrl());
        em.detach(peek);

        Optional<MealSuggestion> suggestion = photoWanted ? suggestionRepository.lockByArticleId(articleId) : Optional.empty();
        Article article = articleRepository.findByIdForUpdate(articleId)
                .orElseThrow(() -> new CustomException(ArticleErrorCode.ARTICLE_NOT_FOUND));
        if (!Objects.equals(article.getVersion(), req.getVersion())) {
            throw new CustomException(ArticleErrorCode.ARTICLE_EDIT_CONFLICT);
        }

        LocalDateTime now = LocalDateTime.now(clock);
        boolean photoChanged = !Objects.equals(article.getImageUrl(), req.getImageUrl());
        if (photoChanged != photoWanted) {
            // 잠그기 전과 뒤의 사진이 다르다(그사이 다른 곳에서 사진을 고쳤다). 후보 행을 잠그지 않은 채 바꾸면
            // 잠금 순서(후보 행 다음 글 행)가 깨지므로 고치기 충돌로 돌려보낸다.
            throw new CustomException(ArticleErrorCode.ARTICLE_EDIT_CONFLICT);
        }
        boolean mealTimeChanged = !Objects.equals(article.getMealTime(), req.getMealTime());
        if ((photoChanged || mealTimeChanged) && article.isExpiredForHome(now)) {
            throw new CustomException(ArticleErrorCode.ARTICLE_EDIT_WINDOW_CLOSED);
        }
        if (photoChanged) {
            articleCommandService.validateImage(req.getImageUrl(), meId);
            if (req.getMethod() == null) {
                throw new CustomException(GlobalErrorCode.BAD_REQUEST, "사진을 바꿀 때는 올린 방법(method)이 필요합니다.");
            }
        }
        RestaurantSnapshot newRestaurant = req.getRestaurant() != null ? req.getRestaurant().toSnapshot() : null;
        boolean restaurantChanged = !sameRestaurant(article.getRestaurant(), newRestaurant);

        TagPlan tags = planTags(article, meId, req.getTaggedMemberIds());

        if (!photoChanged && !mealTimeChanged && !restaurantChanged && tags.isEmpty()) {
            // 바뀐 것이 없다. version 도 수정 시각도 그대로 둔다(같은 요청을 다시 보내도 결과가 같다).
            return new ArticleEditResponse(articleId, article.getVersion(), article.getEditedAt(), false);
        }

        LocalDateTime mealAtKst = mealAtNotAfterPosting(article, req.getMealTime());
        List<Long> added = new ArrayList<>(tags.create());
        tags.reopen().forEach(t -> added.add(t.getTaggedMember().getId()));

        // 1) 태그. 아래 벌크 쿼리가 영속성 문맥을 비우므로(clearAutomatically) 엔티티 변경을 먼저 하고 먼저 flush 된다.
        List<Long> acceptedWithdrawn = new ArrayList<>();
        for (ArticleTag t : tags.withdraw()) {
            if (t.getStatus() == TagStatus.ACCEPTED) acceptedWithdrawn.add(t.getTaggedMember().getId());
            t.close(TagStatus.WITHDRAWN, now);
        }
        tags.reopen().forEach(ArticleTag::reopen);
        for (Long id : tags.create()) {
            tagRepository.save(ArticleTag.of(em.getReference(MemberEntity.class, id), article));
        }
        em.flush();

        // 2) 식사 기록. 뺀 사람의 이 글 기록, 사진이 바뀌면 모든 기록, 끼니만 바뀌면 시각.
        for (Long id : acceptedWithdrawn) {
            mealLogRepository.deleteByArticleIdAndMemberId(articleId, id);
        }
        if (photoChanged) {
            mealLogRepository.deleteByArticle_Id(articleId);
        } else if (mealTimeChanged) {
            mealLogRepository.updateTsByArticleId(articleId, mealAtKst.atZone(KST).toInstant());
        }

        // 3) 글과 후보 행. 벌크 쿼리 뒤라 다시 읽는다(잠금은 이 트랜잭션이 계속 쥐고 있다).
        Article managed = articleRepository.findById(articleId)
                .orElseThrow(() -> new CustomException(ArticleErrorCode.ARTICLE_NOT_FOUND));
        if (restaurantChanged) managed.changeRestaurant(newRestaurant);
        if (mealTimeChanged) managed.changeMealTime(req.getMealTime());
        if (photoChanged) {
            // 옛 사진으로 정한 메뉴를 버리고 새 사진 인식을 기다린다.
            managed.replacePhoto(req.getImageUrl(), req.getMethod());
            suggestion.flatMap(s -> suggestionRepository.findById(s.getId()))
                    .ifPresentOrElse(MealSuggestion::resetForNewPhoto,
                            () -> suggestionRepository.save(MealSuggestion.analyzing(managed, MealAnalysisStatus.PENDING)));
        }
        managed.markEdited(now);
        em.flush(); // 여기서 version 이 1 오른다

        events.publishEvent(new ArticleEditedEvent(articleId, meId,
                photoChanged ? managed.getImageUrl() : null, mealAtKst, added));
        return new ArticleEditResponse(articleId, managed.getVersion(), managed.getEditedAt(), photoChanged);
    }

    /** 고른 끼니 시각. 올린 시각보다 늦으면 올린 시각(이미 먹고 찍은 사진이다). */
    private static LocalDateTime mealAtNotAfterPosting(Article article, LocalTime mealTime) {
        LocalDateTime at = LocalDateTime.of(article.getMealDate(), mealTime);
        LocalDateTime posted = article.getCreatedAt();
        return (posted != null && at.isAfter(posted)) ? posted : at;
    }

    private record TagPlan(List<ArticleTag> withdraw, List<ArticleTag> reopen, List<Long> create) {
        boolean isEmpty() { return withdraw.isEmpty() && reopen.isEmpty() && create.isEmpty(); }
    }

    /** 바라는 태그 목록과 지금 태그를 비교해 할 일을 정한다. 검사만 하고 아직 바꾸지 않는다. */
    private TagPlan planTags(Article article, Long authorId, List<Long> requested) {
        Set<Long> wanted = new LinkedHashSet<>(requested);
        wanted.remove(authorId);
        if (wanted.stream().anyMatch(id -> id == null || id <= 0)) {
            throw new CustomException(GlobalErrorCode.BAD_REQUEST, "태그할 회원이 올바르지 않습니다.");
        }
        Map<Long, ArticleTag> current = new HashMap<>();
        for (ArticleTag t : tagRepository.findByArticle_Id(article.getId())) {
            current.put(t.getTaggedMember().getId(), t);
        }

        List<ArticleTag> withdraw = new ArrayList<>();
        for (ArticleTag t : current.values()) {
            if (!t.getStatus().isClosed() && !wanted.contains(t.getTaggedMember().getId())) withdraw.add(t);
        }
        List<ArticleTag> reopen = new ArrayList<>();
        List<Long> create = new ArrayList<>();
        for (Long id : wanted) {
            ArticleTag t = current.get(id);
            if (t == null) create.add(id);
            else if (t.getStatus() == TagStatus.WITHDRAWN) reopen.add(t);
            else if (t.getStatus().isClosed()) throw new CustomException(ArticleErrorCode.TAG_REFUSED);
            // PENDING·ACCEPTED 는 그대로 둔다
        }

        // 새로 넣거나 다시 넣는 사람은 지금 친구여야 한다(글 작성과 같은 기준). 이미 있던 태그는 묻지 않는다.
        Set<Long> fresh = new HashSet<>(create);
        reopen.forEach(t -> fresh.add(t.getTaggedMember().getId()));
        // 나만 보기 글에는 새로 태그하지 못한다(글 작성과 같은 규칙). 이미 있던 태그는 그대로 둔다.
        if (!fresh.isEmpty() && article.isPrivate()) {
            throw new CustomException(ArticleErrorCode.TAG_NOT_ALLOWED_PRIVATE);
        }
        if (!create.isEmpty() && memberRepository.countByIdIn(new HashSet<>(create)) != create.size()) {
            throw new CustomException(GlobalErrorCode.BAD_REQUEST, "태그할 회원이 올바르지 않습니다.");
        }
        if (!fresh.isEmpty() && !new HashSet<>(friendDirectory.friendIdsOf(authorId)).containsAll(fresh)) {
            throw new CustomException(ArticleErrorCode.TAG_NOT_FRIEND);
        }
        return new TagPlan(withdraw, reopen, create);
    }

    private static boolean sameRestaurant(RestaurantSnapshot a, RestaurantSnapshot b) {
        if (a == null || b == null) return a == b || (isBlank(a) && isBlank(b));
        return Objects.equals(a.getPlaceId(), b.getPlaceId())
                && Objects.equals(a.getPlaceName(), b.getPlaceName())
                && Objects.equals(a.getAddressName(), b.getAddressName())
                && Objects.equals(a.getRoadAddressName(), b.getRoadAddressName())
                && Objects.equals(a.getPhoneNumber(), b.getPhoneNumber())
                && Objects.equals(a.getPlaceUrl(), b.getPlaceUrl())
                && Objects.equals(a.getCategoryGroupCode(), b.getCategoryGroupCode())
                && Objects.equals(a.getCategoryGroupName(), b.getCategoryGroupName())
                && Objects.equals(a.getCategoryName(), b.getCategoryName())
                && Objects.equals(a.getX(), b.getX())
                && Objects.equals(a.getY(), b.getY());
    }

    /** JPA 는 열이 모두 NULL 인 embeddable 을 null 로 읽는다. 모든 값이 비었으면 식당 없음과 같다. */
    private static boolean isBlank(RestaurantSnapshot r) {
        return r == null || (r.getPlaceId() == null && r.getPlaceName() == null && r.getAddressName() == null
                && r.getRoadAddressName() == null && r.getPhoneNumber() == null && r.getPlaceUrl() == null
                && r.getCategoryGroupCode() == null && r.getCategoryGroupName() == null && r.getCategoryName() == null
                && r.getX() == null && r.getY() == null);
    }
}
