package com.example.timetoeat.domain.friend.service;

import com.example.timetoeat.domain.block.service.BlockQueryService;
import com.example.timetoeat.domain.friend.dto.response.*;
import com.example.timetoeat.domain.friend.entity.FriendRequest;
import com.example.timetoeat.domain.friend.entity.FriendRequestStatus;
import com.example.timetoeat.domain.friend.exception.FriendErrorCode;
import com.example.timetoeat.domain.friend.repository.FriendRequestRepository;
import com.example.timetoeat.domain.friend.repository.FriendshipRepository;
import com.example.timetoeat.domain.member.entity.MemberEntity;
import com.example.timetoeat.domain.member.entity.MemberStatus;
import com.example.timetoeat.domain.member.repository.MemberJpaRepository;
import com.example.timetoeat.domain.notification.event.NotificationEvents.FriendRequestAccepted;
import com.example.timetoeat.domain.notification.event.NotificationEvents.FriendRequested;
import com.example.timetoeat.global.error.exception.CustomException;
import lombok.RequiredArgsConstructor;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.data.domain.PageRequest;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

import java.time.Clock;
import java.time.Duration;
import java.time.LocalDateTime;
import java.util.*;
import java.util.function.Function;
import java.util.stream.Collectors;

/**
 * 친구 요청 보내기·수락·거절·취소(#352). 추천 코드로 맺는 기존 방식은 그대로 두고, 요청 수락도 친구의 출처로 더한다.
 *
 * 잠금 순서는 차단·초대·코드 등록과 같다: 두 회원 행을 작은 id부터 잠그고, 그다음 요청 행.
 * 그래서 보내기·수락·차단이 동시에 와도 한 줄로 서고, 같은 두 사람 사이 대기 요청은 하나만 생긴다(pending_key 유일 키가 마지막 방어).
 * 보내기·수락은 READ COMMITTED 로 돈다. MySQL 기본(REPEATABLE READ)이면 잠그기 전 첫 읽기 때 스냅숏이 생겨,
 * 잠금을 기다리는 동안 다른 요청이 커밋한 대기 요청을 못 보고 유일 키 충돌(500)로 끝난다(동시 교차 요청 시험에서 재현).
 * 거절·취소는 상대에게 알리지 않는다. 거절당한 사람은 24시간 동안 같은 사람에게 다시 보낼 수 없다.
 */
@Service
@RequiredArgsConstructor
@Transactional
public class FriendRequestService {

    static final Duration DECLINE_COOLDOWN = Duration.ofHours(24);
    static final int MAX_PENDING_SENT = 30;
    static final int BOX_LIMIT = 50;
    /** 하루에 새로 보낼 수 있는 요청 수. 보내고 취소하고 다시 보내는 식으로 여러 사람에게 퍼붓지 못하게 한다. */
    static final int MAX_SENT_PER_DAY = 50;

    private final FriendRequestRepository requests;
    private final FriendshipRepository friendships;
    private final FriendUnlinkService unlinkService;
    private final FriendDirectory directory;
    private final BlockQueryService blockQuery;
    private final MemberJpaRepository members;
    private final ApplicationEventPublisher events;
    private final Clock clock;

    /** 요청 보내기. 같은 방향 대기 요청이 이미 있으면 그것을 돌려준다(created=false, 알림 없음). */
    @Transactional(isolation = Isolation.READ_COMMITTED)
    public FriendRequestSendResponse send(Long me, Long receiverId) {
        if (me == null || receiverId == null || receiverId <= 0 || receiverId.equals(me)) {
            throw new CustomException(FriendErrorCode.REQUEST_INVALID_TARGET);
        }
        // 무엇을 읽기 전에 먼저 잠근다. 그 뒤의 확인은 모두 잠금 뒤의 값이다
        members.lockPairInIdOrder(Math.min(me, receiverId), Math.max(me, receiverId));
        requireVisibleMember(me, receiverId);
        // 가입(약관·온보딩)을 마치지 않은 회원에게는 보낼 수 없다. 검색에 안 보이는 회원과 같은 404(#500)
        if (members.findOnboardedIds(List.of(receiverId)).isEmpty()) throw new CustomException(FriendErrorCode.MEMBER_NOT_FOUND);
        if (directory.areFriends(me, receiverId)) throw new CustomException(FriendErrorCode.ALREADY_FRIEND);

        Optional<FriendRequest> pending = requests.findByPendingKey(FriendRequest.pairKey(me, receiverId));
        if (pending.isPresent()) {
            FriendRequest r = pending.get();
            if (r.getRequesterId().equals(me)) return new FriendRequestSendResponse(r.getId(), r.getStatus().name(), false);
            throw new CustomException(FriendErrorCode.REVERSE_PENDING);
        }
        LocalDateTime now = LocalDateTime.now(clock);
        if (requests.declinedSince(me, receiverId, now.minus(DECLINE_COOLDOWN))) throw new CustomException(FriendErrorCode.COOLDOWN);
        if (requests.countByRequesterIdAndStatus(me, FriendRequestStatus.PENDING) >= MAX_PENDING_SENT) {
            throw new CustomException(FriendErrorCode.TOO_MANY_REQUESTS);
        }
        if (requests.countByRequesterIdAndCreatedAtAfter(me, now.minusDays(1)) >= MAX_SENT_PER_DAY) {
            throw new CustomException(FriendErrorCode.TOO_MANY_REQUESTS);
        }
        requireRoom(me, receiverId);

        FriendRequest saved = requests.saveAndFlush(new FriendRequest(me, receiverId, now));
        events.publishEvent(new FriendRequested(saved.getId(), me, receiverId));
        return new FriendRequestSendResponse(saved.getId(), saved.getStatus().name(), true);
    }

    /** 받은 사람만 수락한다. 이미 수락한 요청을 다시 수락하면 같은 결과(200). 상대 id를 알아야 잠글 수 있어 먼저 한 번 읽는다. */
    @Transactional(isolation = Isolation.READ_COMMITTED)
    public FriendRelationResponse accept(Long me, Long requestId) {
        Long other = requests.findRequesterIdForReceiver(requestId, me)
                .orElseThrow(() -> new CustomException(FriendErrorCode.REQUEST_NOT_FOUND));
        members.lockPairInIdOrder(Math.min(me, other), Math.max(me, other));
        FriendRequest r = requests.findByIdForUpdate(requestId).orElseThrow(() -> new CustomException(FriendErrorCode.REQUEST_NOT_FOUND));

        if (r.getStatus() == FriendRequestStatus.ACCEPTED && directory.areFriends(me, other)) {
            return new FriendRelationResponse(other, FriendRelation.FRIEND, null);
        }
        if (!r.isPending()) throw new CustomException(FriendErrorCode.REQUEST_CLOSED);
        // 보낸 사람이 그사이 탈퇴하거나 정지됐으면 친구로 만들지 않는다
        if (!isActive(other)) throw new CustomException(FriendErrorCode.REQUEST_CLOSED);
        // 요청을 보낸 뒤 둘 중 누가 친구를 끊었다면 그 요청으로는 다시 맺지 않는다(새 요청이 필요)
        if (unlinkService.unlinkedAfter(me, other, r.getCreatedAt())) throw new CustomException(FriendErrorCode.REQUEST_CLOSED);
        // 차단은 대기 요청을 닫으므로 보통 여기 오지 않는다. 그래도 차단 관계면 친구로 만들지 않는다
        if (blockQuery.isBlockedEitherWay(me, other)) throw new CustomException(FriendErrorCode.REQUEST_CLOSED);
        if (!directory.areFriends(me, other)) requireRoom(me, other);

        LocalDateTime now = LocalDateTime.now(clock);
        friendships.insertIgnore(Math.min(me, other), Math.max(me, other), now);
        unlinkService.relink(me, other); // 전에 끊었던 쌍이면 끊은 기록을 지워 다시 친구로
        r.close(FriendRequestStatus.ACCEPTED, now);
        events.publishEvent(new FriendRequestAccepted(r.getId(), other, me));
        return new FriendRelationResponse(other, FriendRelation.FRIEND, null);
    }

    /** 받은 사람이 거절. 보낸 사람에게 알리지 않는다. 다시 보내도 204. */
    public void decline(Long me, Long requestId) {
        FriendRequest r = requests.findByIdForUpdate(requestId)
                .filter(x -> x.getReceiverId().equals(me))
                .orElseThrow(() -> new CustomException(FriendErrorCode.REQUEST_NOT_FOUND));
        if (r.getStatus() == FriendRequestStatus.DECLINED) return;
        if (!r.isPending()) throw new CustomException(FriendErrorCode.REQUEST_CLOSED);
        r.close(FriendRequestStatus.DECLINED, LocalDateTime.now(clock));
    }

    /** 보낸 사람이 취소. 다시 보내도 204. */
    public void cancel(Long me, Long requestId) {
        FriendRequest r = requests.findByIdForUpdate(requestId)
                .filter(x -> x.getRequesterId().equals(me))
                .orElseThrow(() -> new CustomException(FriendErrorCode.REQUEST_NOT_FOUND));
        if (r.getStatus() == FriendRequestStatus.CANCELED) return;
        if (!r.isPending()) throw new CustomException(FriendErrorCode.REQUEST_CLOSED);
        r.close(FriendRequestStatus.CANCELED, LocalDateTime.now(clock));
    }

    /**
     * 차단할 때 부른다. 두 사람 사이 대기 요청을 닫는다(CLOSED). 부른 쪽이 두 회원 행을 이미 잠갔다.
     * 차단을 풀어도 요청은 되살리지 않는다.
     */
    public void closePendingBetween(Long a, Long b) {
        requests.findByPendingKeyForUpdate(FriendRequest.pairKey(a, b)) // 잠금 읽기라 스냅숏보다 최신 값을 본다
                .ifPresent(r -> r.close(FriendRequestStatus.CLOSED, LocalDateTime.now(clock)));
    }

    @Transactional(readOnly = true)
    public FriendRelationResponse relation(Long me, Long other) {
        if (me == null || other == null || other <= 0 || other.equals(me)) {
            throw new CustomException(FriendErrorCode.REQUEST_INVALID_TARGET);
        }
        requireVisibleMember(me, other);
        if (directory.areFriends(me, other)) return new FriendRelationResponse(other, FriendRelation.FRIEND, null);
        // 가입을 마치지 않은 회원은 검색·요청과 같이 없는 회원으로 본다(#500). 프로필 주소를 직접 열어도 요청 버튼이 나오지 않게
        if (members.findOnboardedIds(List.of(other)).isEmpty()) throw new CustomException(FriendErrorCode.MEMBER_NOT_FOUND);
        return requests.findByPendingKey(FriendRequest.pairKey(me, other))
                .map(r -> new FriendRelationResponse(other,
                        r.getRequesterId().equals(me) ? FriendRelation.SENT : FriendRelation.RECEIVED, r.getId()))
                .orElse(new FriendRelationResponse(other, FriendRelation.NONE, null));
    }

    /** 요청함. box = received(기본) | sent. 대기 요청만, 최근 순, 최대 {@value #BOX_LIMIT}건. */
    @Transactional(readOnly = true)
    public List<FriendRequestItemResponse> box(Long me, String box) {
        boolean sent = "sent".equalsIgnoreCase(box);
        List<FriendRequest> rows = sent
                ? requests.findByRequesterIdAndStatusOrderByIdDesc(me, FriendRequestStatus.PENDING, PageRequest.of(0, BOX_LIMIT))
                : requests.findByReceiverIdAndStatusOrderByIdDesc(me, FriendRequestStatus.PENDING, PageRequest.of(0, BOX_LIMIT));
        if (rows.isEmpty()) return List.of();
        Set<Long> blocked = blockQuery.blockedEitherWay(me);
        Map<Long, MemberEntity> byId = members.findAllById(rows.stream().map(r -> r.otherThan(me)).toList()).stream()
                .collect(Collectors.toMap(MemberEntity::getId, Function.identity()));
        Set<Long> mine = new HashSet<>(directory.friendIdsOf(me));
        // 행마다 areFriends·friendIdsOf 를 부르던 N+1(요청 1건당 SQL 약 14개)을 묶음 조회로 바꾼다. 결과는 같다.
        Set<Long> exact = directory.exactFriendIds(me);
        List<FriendRequest> shown = new ArrayList<>();
        for (FriendRequest r : rows) {
            Long other = r.otherThan(me);
            MemberEntity m = byId.get(other);
            if (m == null || !m.isActive() || blocked.contains(other)) continue;
            // 요청이 대기 중인 사이 추천 코드로 친구가 됐으면 요청함에 보이지 않게 한다(관계 조회도 FRIEND)
            if (mine.contains(other) || exact.contains(other)) continue;
            shown.add(r);
        }
        Map<Long, List<Long>> theirs = mine.isEmpty() ? Map.of()
                : directory.friendIdsOfMany(shown.stream().map(r -> r.otherThan(me)).toList());
        List<FriendRequestItemResponse> out = new ArrayList<>(shown.size());
        for (FriendRequest r : shown) {
            Long other = r.otherThan(me);
            MemberEntity m = byId.get(other);
            out.add(new FriendRequestItemResponse(r.getId(), other, m.getUsername(), m.getProfileImageUrl(),
                    r.getCreatedAt(), mutual(mine, theirs.getOrDefault(other, List.of()))));
        }
        return out;
    }

    @Transactional(readOnly = true)
    public FriendRequestCountResponse count(Long me) {
        // 요청함에 보이는 것만 센다(차단·탈퇴·정지 회원, 그사이 친구가 된 사람 제외). 뱃지와 목록 수가 같게.
        List<FriendRequest> rows = requests.findByReceiverIdAndStatusOrderByIdDesc(me, FriendRequestStatus.PENDING, PageRequest.of(0, BOX_LIMIT));
        if (rows.isEmpty()) return new FriendRequestCountResponse(0);
        Set<Long> blocked = blockQuery.blockedEitherWay(me);
        // 행마다 areFriends 를 부르던 N+1 대신 정확한 친구 집합을 한 번 구한다(30명 제한 없음, areFriends 와 같은 기준)
        Set<Long> exact = directory.exactFriendIds(me);
        Map<Long, MemberEntity> byId = members.findAllById(rows.stream().map(FriendRequest::getRequesterId).toList()).stream()
                .collect(Collectors.toMap(MemberEntity::getId, Function.identity()));
        long n = rows.stream().map(FriendRequest::getRequesterId).filter(id -> {
            MemberEntity m = byId.get(id);
            return m != null && m.isActive() && !blocked.contains(id) && !exact.contains(id);
        }).count();
        return new FriendRequestCountResponse(n);
    }

    /** 내 친구 집합과 상대 친구 목록({@link FriendDirectory#friendIdsOf})의 교집합 크기. */
    static int mutual(Set<Long> myFriends, List<Long> theirFriends) {
        if (myFriends.isEmpty()) return 0;
        int n = 0;
        for (Long id : theirFriends) if (myFriends.contains(id)) n++;
        return n;
    }

    /** 없는 회원, 탈퇴·정지 회원, 차단 관계는 같은 404(차단 여부를 드러내지 않는다). */
    private void requireVisibleMember(Long me, Long other) {
        if (!isActive(other) || blockQuery.isBlockedEitherWay(me, other)) {
            throw new CustomException(FriendErrorCode.MEMBER_NOT_FOUND);
        }
    }

    private boolean isActive(Long memberId) {
        return members.findStatusById(memberId).map(st -> st == MemberStatus.ACTIVE).orElse(false);
    }

    /** 친구 목록은 {@value FriendDirectory#LIMIT}명에서 잘리므로, 꽉 찬 사람은 새 친구를 맺지 못하게 한다. */
    private void requireRoom(Long a, Long b) {
        if (directory.friendIdsOf(a).size() >= FriendDirectory.LIMIT || directory.friendIdsOf(b).size() >= FriendDirectory.LIMIT) {
            throw new CustomException(FriendErrorCode.LIMIT);
        }
    }
}
