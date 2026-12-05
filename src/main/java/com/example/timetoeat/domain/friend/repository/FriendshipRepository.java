package com.example.timetoeat.domain.friend.repository;

import com.example.timetoeat.domain.friend.entity.FriendUnlink;
import com.example.timetoeat.domain.friend.entity.Friendship;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.time.LocalDateTime;
import java.util.List;

public interface FriendshipRepository extends JpaRepository<Friendship, FriendUnlink.Pair> {

    /** 이미 있으면 처음 맺은 시각을 그대로 둔다. low < high 로 넘긴다. */
    @Modifying
    @Query(value = "insert ignore into friendship (member_low_id, member_high_id, created_at) values (:low, :high, :at)",
            nativeQuery = true)
    int insertIgnore(@Param("low") Long low, @Param("high") Long high, @Param("at") LocalDateTime at);

    /** 이 회원과 요청 수락으로 맺은 상대 id(끊은 쌍 포함, 빼는 것은 FriendDirectory). */
    @Query("""
            select case when f.id.memberLowId = :me then f.id.memberHighId else f.id.memberLowId end
            from Friendship f where f.id.memberLowId = :me or f.id.memberHighId = :me
            """)
    List<Long> findFriendIds(@Param("me") Long memberId);

    /** 여러 회원의 요청 수락 관계를 한 번에 읽는다. [low id, high id] 쌍. */
    @Query("select f.id.memberLowId, f.id.memberHighId from Friendship f where f.id.memberLowId in :ids or f.id.memberHighId in :ids")
    List<Object[]> findPairsOf(@Param("ids") java.util.Collection<Long> memberIds);

    default boolean existsPair(Long a, Long b) {
        return existsById(new FriendUnlink.Pair(a, b));
    }
}
