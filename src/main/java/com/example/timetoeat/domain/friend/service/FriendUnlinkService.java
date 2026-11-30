package com.example.timetoeat.domain.friend.service;

import com.example.timetoeat.domain.friend.exception.FriendErrorCode;
import com.example.timetoeat.domain.friend.repository.FriendUnlinkRepository;
import com.example.timetoeat.global.error.exception.CustomException;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Clock;
import java.time.LocalDateTime;

/**
 * 친구 끊기. 추천 코드 기록은 그대로 두고 friend_unlink 에 쌍을 남긴다. 상대에게 알림은 보내지 않는다.
 * 다시 추천 코드로 맺으면 {@link #relink}가 행을 지워 다시 친구가 된다.
 */
@Service
@RequiredArgsConstructor
@Transactional
public class FriendUnlinkService {

    private final FriendUnlinkRepository unlinkRepo;
    private final FriendDirectory friendDirectory;
    private final Clock clock;

    /**
     * DELETE /friends/{id}. 지금 친구면 끊는다. 이미 끊은 상대는 다시 보내도 성공(204)으로 본다.
     * 친구였던 적이 없으면 404, 나 자신·잘못된 id는 400.
     */
    public void removeFriend(Long meId, Long otherId) {
        if (meId == null || otherId == null || otherId <= 0 || otherId.equals(meId)) {
            throw new CustomException(FriendErrorCode.INVALID_TARGET);
        }
        if (unlinkRepo.isUnlinked(meId, otherId)) return;
        if (!friendDirectory.areFriends(meId, otherId)) throw new CustomException(FriendErrorCode.NOT_FRIEND);
        // 시연 회원끼리는 여러 사람이 같이 쓰는 계정이라 한 사람이 끊으면 모두에게 끊긴 채로 남는다
        if (friendDirectory.isDemoPairOnly(meId, otherId)) throw new CustomException(FriendErrorCode.DEMO_PAIR);
        unlink(meId, otherId);
    }

    /**
     * 끊은 사람(by)이 상대(other)와의 친구 관계를 끊은 상태로 남긴다. 친구인지 확인하지 않는다(차단 등 다른 기능이 부른다).
     * 이미 끊겼으면 아무것도 하지 않는다(먼저 끊은 사람이 남음). 부른 쪽 트랜잭션에 참여한다.
     */
    public void unlink(Long by, Long other) {
        requirePair(by, other);
        unlinkRepo.insertIgnore(Math.min(by, other), Math.max(by, other), by, LocalDateTime.now(clock));
    }

    /**
     * 추천 코드 등록으로 두 사람이 다시 맺어져도 되는지. 끊은 적이 없으면 true.
     * 끊은 사람이 직접 등록하거나, 코드가 끊은 뒤에 만들어졌으면(끊은 뒤 새로 나눈 코드) true.
     * 끊긴 쪽이 끊기 전에 받아 둔 코드로 혼자 되돌리는 것은 false. 등록 전에 확인해 코드·쿠폰·알림이 쓰이지 않게 한다.
     */
    @Transactional(readOnly = true)
    public boolean mayRelinkOnRedeem(Long inviterId, Long redeemerId, LocalDateTime codeCreatedAt) {
        requirePair(inviterId, redeemerId);
        return unlinkRepo.findPair(inviterId, redeemerId).map(u ->
                u.getUnlinkedBy().equals(redeemerId)
                        || (codeCreatedAt != null && codeCreatedAt.isAfter(u.getCreatedAt()))
        ).orElse(true);
    }

    /**
     * 두 사람이 since 뒤에 친구를 끊었는지. 끊기 전에 보낸 친구 요청은 끊은 뒤에 수락할 수 없게 쓴다(#352).
     * 그렇지 않으면 끊은 사람의 뜻과 달리 끊기 전 요청 하나로 다시 친구가 된다.
     */
    @Transactional(readOnly = true)
    public boolean unlinkedAfter(Long a, Long b, LocalDateTime since) {
        requirePair(a, b);
        return unlinkRepo.findPair(a, b).map(u -> !u.getCreatedAt().isBefore(since)).orElse(false);
    }

    /** 추천 코드 등록으로 다시 맺어졌을 때 끊은 기록을 지운다. 먼저 {@link #mayRelinkOnRedeem}으로 확인한다. */
    public void relink(Long a, Long b) {
        requirePair(a, b);
        unlinkRepo.deletePair(Math.min(a, b), Math.max(a, b));
    }

    private static void requirePair(Long a, Long b) {
        if (a == null || b == null || a <= 0 || b <= 0 || a.equals(b)) {
            throw new IllegalArgumentException("서로 다른 두 회원 id가 필요합니다.");
        }
    }
}
