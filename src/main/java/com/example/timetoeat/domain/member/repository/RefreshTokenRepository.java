package com.example.timetoeat.domain.member.repository;

import com.example.timetoeat.domain.member.entity.RefreshToken;
import jakarta.persistence.LockModeType;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.Optional;

public interface RefreshTokenRepository extends JpaRepository<RefreshToken, Long> {
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select rt from RefreshToken rt where rt.memberId = :memberId")
    Optional<RefreshToken> findByMemberIdForUpdate(@Param("memberId") Long memberId);

    Optional<RefreshToken> findByMemberId(Long memberId);

    boolean existsByToken(String token);

    @Modifying(clearAutomatically = true, flushAutomatically = true)
    @Query("delete from RefreshToken rt where rt.memberId = :memberId")
    void deleteAllByMemberId(@Param("memberId") Long memberId);

    /**
     * 회원의 refresh 를 넣거나 바꾼다(member_id 유니크). 첫 로그인 두 건이 겹쳐도 충돌 예외가 없다(TX-4).
     * 예외를 잡고 update 로 넘어가던 방식은 트랜잭션이 rollback-only 가 되어 로그인이 500 이었다.
     */
    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query(value = "insert into refresh_token (member_id, token, expired_at, revoked, created_at, updated_at) "
            + "values (:memberId, :token, :expiredAt, false, :now, :now) "
            + "on duplicate key update token = :token, expired_at = :expiredAt, revoked = false, updated_at = :now",
            nativeQuery = true)
    int upsert(@Param("memberId") Long memberId, @Param("token") String token,
               @Param("expiredAt") java.sql.Timestamp expiredAt, @Param("now") java.time.LocalDateTime now);
}
