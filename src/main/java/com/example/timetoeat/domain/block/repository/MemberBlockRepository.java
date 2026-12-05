package com.example.timetoeat.domain.block.repository;

import com.example.timetoeat.domain.block.entity.MemberBlock;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.List;

public interface MemberBlockRepository extends JpaRepository<MemberBlock, MemberBlock.Key> {

    List<MemberBlock> findByBlockerIdOrderByCreatedAtDesc(Long blockerId);

    /** 여러 회원의 차단 관계를 한 번에 읽는다. [차단한 id, 차단된 id] 쌍(방향 무관하게 쓰는 곳은 양쪽에 넣는다). */
    @Query("select b.blockerId, b.blockedId from MemberBlock b where b.blockerId in :ids or b.blockedId in :ids")
    List<Object[]> findPairsOf(@Param("ids") java.util.Collection<Long> memberIds);

    /** 내가 차단했거나 나를 차단한 회원 id. */
    @Query("""
            select case when b.blockerId = :me then b.blockedId else b.blockerId end
            from MemberBlock b where b.blockerId = :me or b.blockedId = :me
            """)
    List<Long> findCounterpartIds(@Param("me") Long me);

    @Query("""
            select count(b) > 0 from MemberBlock b
            where (b.blockerId = :a and b.blockedId = :b) or (b.blockerId = :b and b.blockedId = :a)
            """)
    boolean existsBetween(@Param("a") Long a, @Param("b") Long b);

    /** 이미 있으면 아무것도 하지 않는다. 두 번 눌러도, 동시에 눌러도 1건. */
    @Modifying
    @Query(value = "insert ignore into member_block (blocker_id, blocked_id, created_at) values (:blocker, :blocked, :now)",
            nativeQuery = true)
    int insertIgnore(@Param("blocker") Long blocker, @Param("blocked") Long blocked, @Param("now") java.time.LocalDateTime now);

    @Modifying
    @Query("delete from MemberBlock b where b.blockerId = :blocker and b.blockedId = :blocked")
    int deletePair(@Param("blocker") Long blocker, @Param("blocked") Long blocked);
}
