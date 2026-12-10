package com.example.timetoeat.domain.friend.service;

import com.example.timetoeat.domain.block.service.BlockQueryService;
import com.example.timetoeat.domain.friend.repository.FriendUnlinkRepository;
import com.example.timetoeat.domain.friend.repository.FriendshipRepository;
import com.example.timetoeat.domain.member.entity.MemberEntity;
import com.example.timetoeat.domain.member.repository.MemberJpaRepository;
import com.example.timetoeat.domain.referral.repository.ReferralCodeRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

import com.example.timetoeat.global.auth.demo.DemoAccounts;

import java.util.*;
import java.util.stream.IntStream;

/**
 * "내 친구"의 유일한 출처. 친구 목록 화면(/friends/me/meals)·태그 후보와 홈 피드(F09)가 같이 쓴다.
 * 그래서 목록에 보이는 사람 = 피드에 글이 보이는 사람.
 *
 * 친구 = 추천 코드 수령 관계(양방향, 미수령 코드 제외) 또는 친구 요청을 수락한 관계(friendship), 최대 {@value #LIMIT}명.
 * 전에는 빈자리를 최근 가입 회원으로 채워서 모르는 사람의 글이 홈 피드에 보였다. 이제 채우지 않는다.
 * 시연 회원(시연 로그인 5명)끼리는 추천 관계 없이도 서로 친구로 본다. 시연에서 친구 기능을 보여 주기 위해서다.
 * 나 자신과 실제 회원이 아닌 id(0 이하), ACTIVE 가 아닌 회원(탈퇴·정지)은 들어가지 않는다.
 * 친구를 끊은 쌍(friend_unlink)과 차단 관계(member_block, 어느 쪽이 했든)는 추천 관계나 시연 회원이어도 뺀다. 30명 제한은 뺀 뒤에 센다.
 */
@Component
@RequiredArgsConstructor
@Transactional(readOnly = true)
public class FriendDirectory {
    public static final int LIMIT = 30;
    private static final List<String> DEMO_EMAILS =
            IntStream.rangeClosed(1, 5).mapToObj(DemoAccounts::email).toList();

    private final MemberJpaRepository memberRepo;
    private final ReferralCodeRepository referralRepo;
    private final FriendUnlinkRepository unlinkRepo;
    private final BlockQueryService blockQuery;
    private final FriendshipRepository friendshipRepo;

    /** 친구 회원(추천·요청 수락 관계는 최근 친구부터, 그다음 시연 회원끼리). */
    public List<MemberEntity> friendsOf(Long memberId) {
        // 추천 관계와 요청 수락 관계를 합쳐 최근 친구(큰 id)부터.
        List<Long> candidates = new ArrayList<>(linkedIds(memberId).stream()
                .filter(id -> id != null && id > 0)
                .sorted(Comparator.reverseOrder())
                .toList());

        Map<Long, MemberEntity> demoById = new HashMap<>();
        if (isDemoMember(memberId)) {
            for (MemberEntity m : memberRepo.findByEmailIn(DEMO_EMAILS)) {
                Long id = m.getId();
                if (id != null && id > 0 && !id.equals(memberId) && m.isActive() && !candidates.contains(id)) {
                    demoById.put(id, m);
                    candidates.add(id);
                }
            }
        }

        // 빼는 규칙은 한 줄씩. 30명 제한은 다 뺀 뒤에 적용한다.
        candidates = excludeUnlinked(memberId, candidates);
        candidates = excludeBlocked(memberId, candidates);

        Map<Long, MemberEntity> byId = new HashMap<>(demoById);
        List<Long> toLoad = candidates.stream().filter(id -> !byId.containsKey(id)).toList();
        if (!toLoad.isEmpty()) memberRepo.findAllById(toLoad).forEach(m -> byId.put(m.getId(), m));

        // 없는 회원·탈퇴·정지 회원을 뺀 뒤 30명에서 자른다
        List<MemberEntity> result = new ArrayList<>(LIMIT);
        for (Long id : candidates) {
            if (result.size() >= LIMIT) break;
            MemberEntity m = byId.get(id);
            // 탈퇴·정지 회원은 친구 목록·피드·태그 후보·초대 대상에서 빠진다
            if (m != null && m.isActive()) result.add(m);
        }
        return List.copyOf(result);
    }

    /** 친구 id(순서는 {@link #friendsOf}와 같음). */
    public List<Long> friendIdsOf(Long memberId) {
        return friendsOf(memberId).stream().map(MemberEntity::getId).toList();
    }

    /**
     * 두 회원이 지금 막 친구를 끊었는지(또는 끊는 중인지) 잠금 읽기로 본다(C-2).
     * {@link #areFriends}는 일반 읽기라 같은 트랜잭션에서 먼저 읽은 스냅숏을 본다. 그래서 초대 수락이 친구 확인을 마친 뒤
     * 끊기가 커밋되면 수락이 그대로 성공했다. 수락처럼 친구 관계에 따라 상태를 바꾸는 쓰기는 바꾸기 직전에 이것을 부른다.
     * 이 호출 뒤 같은 쌍의 끊기는 이 트랜잭션이 끝날 때까지 기다리므로, 끊기와 수락은 늘 한쪽이 먼저 끝난 순서가 된다.
     * 바깥 쓰기 트랜잭션에 참여해야 잠금이 의미가 있다.
     */
    public boolean unlinkedLocking(Long a, Long b) {
        if (a == null || b == null || a.equals(b)) return false;
        return unlinkRepo.countPairForShare(Math.min(a, b), Math.max(a, b)) > 0;
    }

    /**
     * 두 회원이 친구인지. {@link #friendsOf}와 같은 기준(추천·요청 수락 관계 또는 시연 회원끼리, 끊은 쌍·차단 관계·탈퇴·정지 회원 제외)이지만 30명에서 자르지 않는다.
     * 권한 확인처럼 정확해야 하는 곳에서 쓴다.
     */
    public boolean areFriends(Long a, Long b) {
        if (a == null || b == null || a <= 0 || b <= 0 || a.equals(b)) return false;
        if (unlinkRepo.isUnlinked(a, b)) return false;
        if (blockQuery.isBlockedEitherWay(a, b)) return false;
        // friendsOf 와 같게 탈퇴·정지 회원은 친구로 보지 않는다
        if (!isActiveMember(a) || !isActiveMember(b)) return false;
        if (referralRepo.findFriendIds(a).contains(b)) return true;
        if (friendshipRepo.existsPair(a, b)) return true;
        return isDemoMember(a) && isDemoMember(b);
    }

    /**
     * 나와 {@link #areFriends}가 참인 회원 전체(30명에서 자르지 않음). 목록의 행마다 areFriends 를 부르던 곳(요청함·뱃지·검색)이
     * 대신 쓴다. 회원 수와 상관없이 쿼리 약 6개.
     */
    public Set<Long> exactFriendIds(Long me) {
        if (me == null || me <= 0 || !isActiveMember(me)) return Set.of();
        Set<Long> ids = new HashSet<>(linkedIds(me));
        if (isDemoMember(me)) {
            for (MemberEntity m : memberRepo.findByEmailIn(DEMO_EMAILS)) ids.add(m.getId());
        }
        ids.remove(me);
        ids.removeIf(id -> id == null || id <= 0);
        if (ids.isEmpty()) return Set.of();
        ids.removeAll(unlinkRepo.findUnlinkedIds(me));
        ids.removeAll(blockQuery.blockedEitherWay(me));
        if (ids.isEmpty()) return Set.of();
        Set<Long> out = new HashSet<>();
        for (MemberEntity m : memberRepo.findAllById(ids)) if (m.isActive()) out.add(m.getId());
        return out;
    }

    /**
     * 여러 회원 각각의 {@link #friendIdsOf}(같은 규칙·같은 순서·30명 제한). 함께 아는 친구 수를 셀 때 상대마다 friendIdsOf 를
     * 부르던 N+1 을 없앤다. 회원 수와 상관없이 쿼리 약 6개. 결과 키는 넘긴 회원 id 전부(친구가 없으면 빈 목록).
     */
    public Map<Long, List<Long>> friendIdsOfMany(Collection<Long> memberIds) {
        Set<Long> owners = new LinkedHashSet<>();
        if (memberIds != null) for (Long id : memberIds) if (id != null) owners.add(id);
        if (owners.isEmpty()) return Map.of();

        Map<Long, Set<Long>> linked = new HashMap<>();
        for (Object[] row : referralRepo.findFriendPairsOf(owners)) link(linked, owners, (Long) row[0], (Long) row[1]);
        for (Object[] row : friendshipRepo.findPairsOf(owners)) link(linked, owners, (Long) row[0], (Long) row[1]);
        Map<Long, Set<Long>> unlinked = new HashMap<>();
        for (Object[] row : unlinkRepo.findPairsOf(owners)) link(unlinked, owners, (Long) row[0], (Long) row[1]);
        Map<Long, Set<Long>> blocked = blockQuery.blockedEitherWayMany(owners);

        // 시연 회원 목록은 한 번만 읽는다. isDemoMember 와 같게 상태와 상관없이 이메일로 판단한다
        List<MemberEntity> demos = memberRepo.findByEmailIn(DEMO_EMAILS);
        Set<Long> demoIds = new HashSet<>();
        for (MemberEntity m : demos) if (m.getId() != null) demoIds.add(m.getId());

        Map<Long, List<Long>> candidatesByOwner = new LinkedHashMap<>();
        Map<Long, MemberEntity> demoById = new HashMap<>();
        Set<Long> toLoad = new HashSet<>();
        for (Long me : owners) {
            // friendsOf 와 같은 순서로 같은 규칙을 적용한다
            List<Long> candidates = new ArrayList<>(linked.getOrDefault(me, Set.of()).stream()
                    .filter(id -> id != null && id > 0 && !id.equals(me))
                    .sorted(Comparator.reverseOrder())
                    .toList());
            Set<Long> fromDemo = new HashSet<>();
            if (demoIds.contains(me)) {
                for (MemberEntity m : demos) {
                    Long id = m.getId();
                    if (id != null && id > 0 && !id.equals(me) && m.isActive() && !candidates.contains(id)) {
                        demoById.put(id, m);
                        fromDemo.add(id);
                        candidates.add(id);
                    }
                }
            }
            Set<Long> cut = unlinked.getOrDefault(me, Set.of());
            Set<Long> blk = blocked.getOrDefault(me, Set.of());
            candidates = candidates.stream().filter(id -> !cut.contains(id) && !blk.contains(id)).toList();
            for (Long id : candidates) if (!fromDemo.contains(id)) toLoad.add(id);
            candidatesByOwner.put(me, candidates);
        }

        Map<Long, MemberEntity> byId = new HashMap<>();
        if (!toLoad.isEmpty()) memberRepo.findAllById(toLoad).forEach(m -> byId.put(m.getId(), m));
        Map<Long, List<Long>> out = new LinkedHashMap<>();
        for (var e : candidatesByOwner.entrySet()) {
            List<Long> result = new ArrayList<>(LIMIT);
            for (Long id : e.getValue()) {
                if (result.size() >= LIMIT) break;
                MemberEntity m = byId.containsKey(id) ? byId.get(id) : demoById.get(id);
                if (m != null && m.isActive()) result.add(id);
            }
            out.put(e.getKey(), List.copyOf(result));
        }
        return out;
    }

    /** 쌍 (a, b) 를 owners 에 든 쪽의 상대로 넣는다(양방향). */
    private static void link(Map<Long, Set<Long>> into, Set<Long> owners, Long a, Long b) {
        if (a == null || b == null || a.equals(b)) return;
        if (owners.contains(a)) into.computeIfAbsent(a, k -> new HashSet<>()).add(b);
        if (owners.contains(b)) into.computeIfAbsent(b, k -> new HashSet<>()).add(a);
    }

    /** 추천·요청 수락 관계 없이 시연 회원끼리라서만 친구인 쌍인지. */
    public boolean isDemoPairOnly(Long a, Long b) {
        return !referralRepo.findFriendIds(a).contains(b) && !friendshipRepo.existsPair(a, b)
                && isDemoMember(a) && isDemoMember(b);
    }

    /** 추천 코드 관계와 요청 수락 관계의 상대 id(끊은 쌍·차단 관계를 빼기 전). */
    private Set<Long> linkedIds(Long memberId) {
        Set<Long> ids = new HashSet<>(referralRepo.findFriendIds(memberId));
        ids.addAll(friendshipRepo.findFriendIds(memberId));
        ids.remove(memberId);
        return ids;
    }

    /** 친구를 끊은 상대를 뺀다(friend_unlink, 양쪽 방향). */
    private List<Long> excludeUnlinked(Long memberId, List<Long> ids) {
        if (ids.isEmpty()) return ids;
        Set<Long> unlinked = new HashSet<>(unlinkRepo.findUnlinkedIds(memberId));
        if (unlinked.isEmpty()) return ids;
        return ids.stream().filter(id -> !unlinked.contains(id)).toList();
    }

    /** 차단한 회원과 나를 차단한 회원을 뺀다(member_block, 양쪽 방향). */
    private List<Long> excludeBlocked(Long memberId, List<Long> ids) {
        if (ids.isEmpty()) return ids;
        Set<Long> blocked = blockQuery.blockedEitherWay(memberId);
        if (blocked.isEmpty()) return ids;
        return ids.stream().filter(id -> !blocked.contains(id)).toList();
    }

    private boolean isActiveMember(Long memberId) {
        return memberRepo.findStatusById(memberId)
                .map(st -> st == com.example.timetoeat.domain.member.entity.MemberStatus.ACTIVE).orElse(false);
    }

    private boolean isDemoMember(Long memberId) {
        return memberId != null && memberRepo.findById(memberId)
                .map(m -> DemoAccounts.isDemoEmail(m.getEmail())).orElse(false);
    }
}
