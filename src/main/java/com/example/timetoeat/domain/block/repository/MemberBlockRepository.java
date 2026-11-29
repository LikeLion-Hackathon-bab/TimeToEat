package com.example.timetoeat.domain.block.repository;

import com.example.timetoeat.domain.block.entity.MemberBlock;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.List;

public interface MemberBlockRepository extends JpaRepository<MemberBlock, MemberBlock.Key> {

    List<MemberBlock> findByBlockerIdOrderByCreatedAtDesc(Long blockerId);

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
