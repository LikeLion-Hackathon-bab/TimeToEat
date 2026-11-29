package com.example.timetoeat.domain.friend.repository;

import com.example.timetoeat.domain.friend.entity.FriendUnlink;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.time.LocalDateTime;
import java.util.List;

public interface FriendUnlinkRepository extends JpaRepository<FriendUnlink, FriendUnlink.Pair> {

    /** 끊은 행을 남긴다. 이미 있으면(같은 요청 두 번, 동시 요청) 아무것도 바꾸지 않는다. low < high 로 넘긴다. */
    @Modifying
    @Query(value = "insert ignore into friend_unlink (member_low_id, member_high_id, created_at) values (:low, :high, :at)",
            nativeQuery = true)
    int insertIgnore(@Param("low") Long low, @Param("high") Long high, @Param("at") LocalDateTime at);

    /** 다시 친구가 될 때(추천 코드 등록) 그 쌍의 행을 지운다. */
    @Modifying
    @Query("delete from FriendUnlink u where u.id.memberLowId = :low and u.id.memberHighId = :high")
    int deletePair(@Param("low") Long low, @Param("high") Long high);

    /** 이 회원과 끊은 상대 id. */
    @Query("""
            select case when u.id.memberLowId = :me then u.id.memberHighId else u.id.memberLowId end
            from FriendUnlink u where u.id.memberLowId = :me or u.id.memberHighId = :me
            """)
    List<Long> findUnlinkedIds(@Param("me") Long memberId);

    default boolean isUnlinked(Long a, Long b) {
        return existsById(new FriendUnlink.Pair(a, b));
    }
}
