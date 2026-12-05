package com.example.timetoeat.qa;

import com.example.timetoeat.domain.friend.service.FriendDirectory;
import com.example.timetoeat.domain.member.entity.MemberEntity;
import com.example.timetoeat.global.auth.demo.DemoAccounts;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

import java.util.*;

import static org.junit.jupiter.api.Assertions.assertEquals;

/**
 * 친구 묶음 조회(요청함·검색·추천 N+1 수정)가 하나씩 부르던 것과 결과가 같은지 확인한다.
 * 추천 관계·요청 수락·끊은 쌍·차단(양방향)·정지·탈퇴·시연 회원끼리·30명 제한을 섞은 무작위 그래프에서
 * friendIdsOfMany == 회원마다 friendIdsOf, exactFriendIds == areFriends 가 참인 회원.
 */
class FriendDirectoryBatchIT extends QaIntegrationSupport {
    @Autowired FriendDirectory directory;

    private MemberEntity demo(int i) {
        return members.findByEmail(DemoAccounts.email(i)).orElseGet(() -> {
            MemberEntity m = memberWithoutAgreements("시연" + i);
            jdbc.update("update member set email=? where id=?", DemoAccounts.email(i), m.getId());
            return members.findById(m.getId()).orElseThrow();
        });
    }

    @Test
    void batchMatchesOneByOne() {
        Random rnd = new Random(20261206);
        List<Long> ids = new ArrayList<>();
        for (int i = 0; i < 40; i++) ids.add(member("묶음" + i).getId());
        for (int i = 1; i <= 3; i++) ids.add(demo(i).getId());
        // 한 명은 친구가 30명을 넘게(제한 확인)
        long hub = ids.get(0);
        for (int i = 1; i < 36; i++) befriend(members.findById(hub).orElseThrow(), members.findById(ids.get(i)).orElseThrow());
        for (int k = 0; k < 120; k++) {
            long a = ids.get(rnd.nextInt(ids.size())), b = ids.get(rnd.nextInt(ids.size()));
            if (a == b) continue;
            long lo = Math.min(a, b), hi = Math.max(a, b);
            switch (rnd.nextInt(5)) {
                case 0, 1 -> { // 추천 코드는 받는 사람당 1개(유일 키)
                    Integer used = jdbc.queryForObject("select count(*) from referral_code where used_by_id=?", Integer.class, b);
                    if (used == 0) befriend(members.findById(a).orElseThrow(), members.findById(b).orElseThrow());
                }
                case 2 -> jdbc.update("insert ignore into friendship (member_low_id, member_high_id, created_at) values (?, ?, now())", lo, hi);
                case 3 -> jdbc.update("insert ignore into friend_unlink (member_low_id, member_high_id, unlinked_by, created_at) values (?, ?, ?, now(6))", lo, hi, a);
                default -> jdbc.update("insert ignore into member_block (blocker_id, blocked_id, created_at) values (?, ?, now(6))", a, b);
            }
        }
        jdbc.update("update member set status='SUSPENDED' where id in (?, ?)", ids.get(5), ids.get(17));
        jdbc.update("update member set status='WITHDRAWN' where id in (?, ?)", ids.get(9), ids.get(41));

        Map<Long, List<Long>> many = directory.friendIdsOfMany(ids);
        for (Long me : ids) {
            assertEquals(directory.friendIdsOf(me), many.get(me), "friendIdsOf " + me);
            Set<Long> exact = new HashSet<>();
            for (Long other : ids) if (directory.areFriends(me, other)) exact.add(other);
            assertEquals(exact, directory.exactFriendIds(me), "exactFriendIds " + me);
        }
        org.junit.jupiter.api.Assertions.assertTrue(many.get(hub).size() <= FriendDirectory.LIMIT, "30명 제한");
        org.junit.jupiter.api.Assertions.assertTrue(directory.exactFriendIds(hub).size() > FriendDirectory.LIMIT, "정확한 집합은 자르지 않는다");
    }
}
