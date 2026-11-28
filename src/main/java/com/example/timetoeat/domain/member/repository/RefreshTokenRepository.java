package com.example.timetoeat.domain.member.repository;

import com.example.timetoeat.domain.member.entity.RefreshToken;
import jakarta.persistence.LockModeType;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.Date;
import java.util.List;
import java.util.Optional;

/** refresh 토큰은 기기(로그인)마다 한 행이다. 회원 한 명이 여러 행을 가질 수 있다. */
public interface RefreshTokenRepository extends JpaRepository<RefreshToken, Long> {
    /** 갱신·로그아웃은 쿠키의 토큰 행을 잠그고 처리한다(같은 기기의 동시 갱신 직렬화). */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select rt from RefreshToken rt where rt.token = :token")
    Optional<RefreshToken> findByTokenForUpdate(@Param("token") String token);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select rt from RefreshToken rt where rt.id = :id")
    Optional<RefreshToken> findByIdForUpdate(@Param("id") Long id);

    /** 최근 사용 순. 기기 수 상한을 넘으면 뒤쪽(오래 안 쓴 기기)부터 지운다. */
    List<RefreshToken> findAllByMemberIdOrderByUpdatedAtDescIdDesc(Long memberId);

    boolean existsByMemberId(Long memberId);

    boolean existsByToken(String token);

    @Modifying(clearAutomatically = true, flushAutomatically = true)
    @Query("delete from RefreshToken rt where rt.memberId = :memberId and rt.expiredAt < :now")
    int deleteExpiredByMemberId(@Param("memberId") Long memberId, @Param("now") Date now);

    @Modifying(clearAutomatically = true, flushAutomatically = true)
    @Query("delete from RefreshToken rt where rt.memberId = :memberId")
    void deleteAllByMemberId(@Param("memberId") Long memberId);
}
