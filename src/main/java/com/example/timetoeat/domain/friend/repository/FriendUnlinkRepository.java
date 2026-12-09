package com.example.timetoeat.domain.friend.repository;

import com.example.timetoeat.domain.friend.entity.FriendUnlink;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.time.LocalDateTime;
import java.util.List;

public interface FriendUnlinkRepository extends JpaRepository<FriendUnlink, FriendUnlink.Pair> {

    /** 끊은 행을 남긴다. 이미 있으면(같은 요청 두 번, 동시 요청) 먼저 끊은 사람·시각을 그대로 둔다. low < high 로 넘긴다. */
    @Modifying
    @Query(value = "insert ignore into friend_unlink (member_low_id, member_high_id, unlinked_by, created_at) values (:low, :high, :by, :at)",
            nativeQuery = true)
    int insertIgnore(@Param("low") Long low, @Param("high") Long high, @Param("by") Long by, @Param("at") LocalDateTime at);

    default java.util.Optional<FriendUnlink> findPair(Long a, Long b) {
        return findById(new FriendUnlink.Pair(a, b));
    }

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

    /** 여러 회원의 끊은 쌍을 한 번에 읽는다. [low id, high id] 쌍. */
    @Query("select u.id.memberLowId, u.id.memberHighId from FriendUnlink u where u.id.memberLowId in :ids or u.id.memberHighId in :ids")
    List<Object[]> findPairsOf(@Param("ids") java.util.Collection<Long> memberIds);

    /**
     * 끊은 행이 있는지 잠금 읽기(FOR SHARE)로 센다. low < high 로 넘긴다.
     * 일반 읽기와 달리 트랜잭션 스냅숏이 아닌 마지막 커밋 값을 보고, 아직 커밋 안 된 끊기는 끝날 때까지 기다린다.
     * 행이 없으면 그 자리를 잠가, 이 트랜잭션이 끝나기 전에는 같은 쌍의 끊기 INSERT 가 기다린다.
     */
    @Query(value = "select count(*) from friend_unlink where member_low_id = :low and member_high_id = :high for share",
            nativeQuery = true)
    int countPairForShare(@Param("low") Long low, @Param("high") Long high);

    default boolean isUnlinked(Long a, Long b) {
        return existsById(new FriendUnlink.Pair(a, b));
    }
}
