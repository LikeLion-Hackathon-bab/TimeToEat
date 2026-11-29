package com.example.timetoeat.domain.block.service;

import com.example.timetoeat.domain.block.dto.BlockedMemberResponse;
import com.example.timetoeat.domain.block.exception.BlockErrorCode;
import com.example.timetoeat.domain.block.repository.MemberBlockRepository;
import com.example.timetoeat.domain.friend.service.FriendRequestService;
import com.example.timetoeat.domain.friend.service.FriendUnlinkService;
import com.example.timetoeat.domain.member.entity.MemberEntity;
import com.example.timetoeat.domain.member.repository.MemberJpaRepository;
import com.example.timetoeat.global.error.exception.CustomException;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Clock;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;
import java.util.function.Function;
import java.util.stream.Collectors;

@Service
@RequiredArgsConstructor
@Transactional
public class BlockCommandService {
    private final MemberBlockRepository blocks;
    private final MemberJpaRepository members;
    private final FriendUnlinkService friendUnlink;
    private final FriendRequestService friendRequests;
    private final JdbcTemplate jdbc;
    private final Clock clock;

    /**
     * 차단. 이미 차단했으면 그대로 둔다(PUT, 204).
     * 친구 관계도 끊는다. 그래서 차단을 풀어도 친구가 저절로 돌아오지 않는다(다시 맺으려면 추천 코드를 다시 등록).
     * 둘 사이 대기 중인 초대와 친구 요청은 양쪽 다 닫는다. 차단 중에는 FriendDirectory가 차단 표를 보고 서로 뺀다.
     */
    public void block(Long me, Long target) {
        validateTarget(me, target);
        // 초대 보내기와 같은 순서(작은 id부터)로 두 회원 행을 잠근다. 차단과 초대가 동시에 와도 한 줄로 선다.
        jdbc.queryForList("select id from member where id in (?, ?) order by id for update", Long.class,
                Math.min(me, target), Math.max(me, target));
        blocks.insertIgnore(me, target, LocalDateTime.now(clock));
        friendUnlink.unlink(me, target);
        friendRequests.closePendingBetween(me, target); // 대기 중인 친구 요청도 닫는다(차단을 풀어도 되살리지 않음)
        jdbc.update("update invitation set status='CANCELLED' where status='PENDING' "
                + "and ((inviter_id=? and invitee_id=?) or (inviter_id=? and invitee_id=?))", me, target, target, me);
    }

    /** 차단 해제. 차단한 적이 없어도 204. 친구 관계는 되살리지 않는다. */
    public void unblock(Long me, Long target) {
        validateTarget(me, target);
        blocks.deletePair(me, target);
    }

    @Transactional(readOnly = true)
    public List<BlockedMemberResponse> myBlocks(Long me) {
        var rows = blocks.findByBlockerIdOrderByCreatedAtDesc(me);
        if (rows.isEmpty()) return List.of();
        Map<Long, MemberEntity> byId = members.findAllById(rows.stream().map(r -> r.getBlockedId()).toList())
                .stream().collect(Collectors.toMap(MemberEntity::getId, Function.identity()));
        return rows.stream()
                .filter(r -> byId.containsKey(r.getBlockedId()))
                .map(r -> {
                    MemberEntity m = byId.get(r.getBlockedId());
                    return new BlockedMemberResponse(m.getId(), m.getUsername(), m.getProfileImageUrl(), r.getCreatedAt());
                })
                .toList();
    }

    private void validateTarget(Long me, Long target) {
        if (target == null || target <= 0) throw new CustomException(BlockErrorCode.MEMBER_NOT_FOUND);
        if (target.equals(me)) throw new CustomException(BlockErrorCode.CANNOT_BLOCK_SELF);
        if (!members.existsById(target)) throw new CustomException(BlockErrorCode.MEMBER_NOT_FOUND);
    }
}
