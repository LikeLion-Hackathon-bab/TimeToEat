package com.example.timetoeat.domain.post.application.service;

import com.example.timetoeat.domain.post.application.port.dto.AuthorInfo;
import com.example.timetoeat.domain.post.application.port.dto.ParticipationInfo;
import com.example.timetoeat.domain.post.application.port.in.usecase.GetPostUseCase;
import com.example.timetoeat.domain.post.application.port.out.LoadPost;
import com.example.timetoeat.domain.post.application.port.data.PostData;
import com.example.timetoeat.domain.post.application.port.dto.response.PostRes;
import com.example.timetoeat.domain.post.domain.CloseReason;
import com.example.timetoeat.domain.post.domain.Status;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;
import java.util.List;
import java.util.stream.Collectors;

@Service
@RequiredArgsConstructor
@Transactional(readOnly = true)
public class PostQueryService implements GetPostUseCase {

    private final LoadPost loadPost;
    private final com.example.timetoeat.domain.subscription.adap.out.persistence.SubscriptionRepository subscriptions;
    private final com.example.timetoeat.domain.participation.request.JoinRequestRepository joinRequests;
    private final org.springframework.jdbc.core.JdbcTemplate jdbc;
    private final com.example.timetoeat.domain.block.service.BlockQueryService blocks;

    /** 요청한 회원 기준 표시값(E2E-12). 목록은 한 번에 모아 읽는다(공고마다 쿼리하지 않게). */
    private record ViewerState(java.util.Set<Long> subscribed, java.util.Map<Long, String> requests,
                               java.util.Map<Long, Integer> pending, java.util.Set<Long> confirmed) {
        static final ViewerState NONE = new ViewerState(java.util.Set.of(), java.util.Map.of(), java.util.Map.of(), java.util.Set.of());
    }

    private ViewerState viewerState(List<PostData> data, Long viewerId) {
        if (viewerId == null || data.isEmpty()) return ViewerState.NONE;
        List<Long> ids = data.stream().map(PostData::postId).toList();
        var subscribed = new java.util.HashSet<>(subscriptions.findSubscribedPostIds(viewerId, ids));
        var requests = new java.util.HashMap<Long, String>();
        for (Object[] row : joinRequests.findStatusesOf(viewerId, ids)) {
            var status = (com.example.timetoeat.domain.participation.request.JoinRequestStatus) row[1];
            // 승인된 신청은 participants 에 들어가므로 따로 보이지 않는다
            if (status != com.example.timetoeat.domain.participation.request.JoinRequestStatus.APPROVED)
                requests.put((Long) row[0], status.name());
        }
        List<Long> mine = data.stream().filter(d -> viewerId.equals(d.authorId()) && d.approvalRequired())
                .map(PostData::postId).toList();
        var pending = new java.util.HashMap<Long, Integer>();
        if (!mine.isEmpty())
            for (Object[] row : joinRequests.countPending(mine)) pending.put((Long) row[0], ((Number) row[1]).intValue());
        // 구독한 공고 중 확정 약속이 있는지 DB 를 봐야 아는 것만 한 번에 읽는다(공고마다 세지 않게, #647)
        List<Long> check = data.stream()
                .filter(d -> subscribed.contains(d.postId()) && needsConfirmedLookup(d))
                .map(PostData::postId).toList();
        java.util.Set<Long> confirmed = check.isEmpty() ? java.util.Set.of() : new java.util.HashSet<>(jdbc.queryForList(
                "select distinct post_id from confirmed_meeting where post_id in ("
                        + String.join(",", java.util.Collections.nCopies(check.size(), "?")) + ")",
                Long.class, check.toArray()));
        return new ViewerState(subscribed, requests, pending, confirmed);
    }


    // 인터페이스 default 메서드로 두면 클래스의 @Transactional이 걸리지 않아 지연 로딩이 실패한다
    @Override
    public List<PostRes> getPosts() {
        return getPosts(null);
    }

    @Override
    public PostRes getPost(com.example.timetoeat.domain.post.domain.vo.post.PostId postId) {
        return getPost(postId, null);
    }

    @Override
    public List<PostRes> getPosts(Long viewerId) {
        return getPosts(viewerId, false);
    }

    @Override
    public List<PostRes> getPosts(Long viewerId, boolean includeFull) {
        // 차단 관계(어느 쪽이든)인 회원의 공고는 목록에서 뺀다. 차단 id 는 한 번만 읽는다(공고 수와 무관)
        java.util.Set<Long> blocked = blocks.blockedEitherWay(viewerId);
        List<PostData> postDataList = loadPost.findAllPosts(includeFull).stream()
                .filter(d -> !blocked.contains(d.authorId())).toList();
        ViewerState state = viewerState(postDataList, viewerId);

        return postDataList.stream()
                .map(data -> toPostRes(data, viewerId, state))
                .collect(Collectors.toList());
    }

    @Override
    public PostRes getPost(com.example.timetoeat.domain.post.domain.vo.post.PostId postId, Long viewerId) {
        PostData data = loadPost.findPostData(postId);
        if (hiddenByBlock(data, viewerId)) throw new com.example.timetoeat.global.error.exception.CustomException(
                com.example.timetoeat.global.error.GlobalErrorCode.NOT_FOUND, "공고를 찾을 수 없습니다");
        return toPostRes(data, viewerId, viewerState(List.of(data), viewerId));
    }

    /**
     * 작성자와 차단 관계면 없는 공고처럼 404. 이미 함께 참여 중이면 그대로 보인다(나가기로 정리한다).
     * 작성자 본인 화면(수정·승인 응답)은 걸리지 않는다.
     */
    private boolean hiddenByBlock(PostData data, Long viewerId) {
        if (viewerId == null || viewerId.equals(data.authorId())) return false;
        if (data.participants().stream().anyMatch(p -> viewerId.equals(p.authorId()))) return false;
        return blocks.isBlockedEitherWay(viewerId, data.authorId());
    }

    private PostRes toPostRes(PostData data, Long viewerId, ViewerState state) {
        AuthorInfo authorInfo = new AuthorInfo(
                data.authorId(),
                data.authorName(),
                data.authorProfileImageUrl()
        );

        boolean subscribed = state.subscribed().contains(data.postId());
        List<ParticipationInfo> participantInfoList = data.participants().stream()
                .map(p -> new ParticipationInfo(p.authorId(),p.name(), p.profileImageUrl()))
                .collect(Collectors.toList());

        return new PostRes(
                data.postId(),
                data.createdAt(),
                authorInfo,
                data.message(),
                data.meetingAt(),
                data.location(),
                participantInfoList,
                data.targetCount(),
                data.expiredAt(),
                effectiveStatus(data).name(),
                effectiveReason(data) == null ? null : effectiveReason(data).name(),
                viewerId != null && participantInfoList.stream().anyMatch(p -> viewerId.equals(p.authorId())),
                data.version(),
                data.approvalRequired(),
                state.requests().get(data.postId()),
                state.pending().getOrDefault(data.postId(), 0),
                subscribed,
                subscribed && subscriptionEnded(data, state.confirmed())
        );
    }

    /**
     * 빈자리 알림이 더는 올 수 없는 공고(E2E-12): 확정·취소됐거나 만날 시간이 지났거나 확정 약속이 생김.
     * 마감(CLOSED)만으로는 끝이 아니다. 마지막 참여자가 나가면 다시 모집(RoomLeaveService)될 수 있다.
     */
    private static boolean subscriptionEnded(PostData data, java.util.Set<Long> confirmed) {
        if (data.status() == Status.COMPLETED || data.status() == Status.CANCELED) return true;
        if (data.meetingAt() == null || !data.meetingAt().isAfter(LocalDateTime.now())) return true;
        if (data.status() == Status.OPEN) return false;
        return confirmed.contains(data.postId());
    }

    /** 위 판정에서 확정 약속 표를 봐야 하는 공고. 완료·취소·지난 약속·모집 중은 표를 보지 않고 정해진다. */
    private static boolean needsConfirmedLookup(PostData data) {
        return data.status() != Status.COMPLETED && data.status() != Status.CANCELED && data.status() != Status.OPEN
                && data.meetingAt() != null && data.meetingAt().isAfter(LocalDateTime.now());
    }

    /** 만료 시각이 지난 OPEN(스케줄러 반영 전 최대 1분)은 이미 신청할 수 없으므로 CLOSED·EXPIRED로 보여 준다. */
    private static boolean lazilyExpired(PostData data) {
        return data.status() == Status.OPEN && data.expiredAt() != null && !data.expiredAt().isAfter(LocalDateTime.now());
    }

    private static Status effectiveStatus(PostData data) {
        return lazilyExpired(data) ? Status.CLOSED : data.status();
    }

    private static CloseReason effectiveReason(PostData data) {
        return lazilyExpired(data) ? CloseReason.EXPIRED : data.closeReason();
    }
}
