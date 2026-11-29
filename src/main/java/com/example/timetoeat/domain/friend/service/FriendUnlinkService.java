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
        unlink(meId, otherId);
    }

    /**
     * 두 회원의 친구 관계를 끊은 상태로 남긴다. 친구인지 확인하지 않는다(차단 등 다른 기능이 부른다).
     * 이미 끊겼으면 아무것도 하지 않는다. 순서는 상관없다. 부른 쪽 트랜잭션에 참여한다.
     */
    public void unlink(Long a, Long b) {
        requirePair(a, b);
        unlinkRepo.insertIgnore(Math.min(a, b), Math.max(a, b), LocalDateTime.now(clock));
    }

    /** 다시 친구가 됐을 때(추천 코드 등록) 끊은 기록을 지운다. 없으면 아무것도 하지 않는다. */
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
