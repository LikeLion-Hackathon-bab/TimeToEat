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
    /**
     * 갱신·로그아웃은 먼저 잠그지 않고 쿠키 토큰의 행 id 를 찾은 뒤, 그 행을 PK 로만 잠근다(#630).
     * token·previous_token 색인으로 잠금 조회하면 색인 항목(없으면 빈 구간)을 잡은 채 행을 기다린다.
     * 그 사이 행을 잡은 회전이 그 색인 항목을 바꾸려 하면 서로 기다려 교착(1213)이 난다.
     */
    @Query("select rt.id from RefreshToken rt where rt.token = :token")
    Optional<Long> findIdByToken(@Param("token") String token);

    /** 잠그지 않고 이 토큰이 바로 앞 토큰인 행 id 를 찾는다. 유예 여부는 행을 잠근 뒤 다시 본다. */
    @Query("select rt.id from RefreshToken rt where rt.previousToken = :token")
    List<Long> findIdsByPreviousToken(@Param("token") String token);

    /**
     * 기기 행 하나를 PK 로 잠근다. 잠금을 기다린 뒤에는 최신 커밋 값을 읽는다(잠금 읽기).
     * 같은 행 객체가 이미 영속성 컨텍스트에 있으면 값을 새로 읽지 않으므로, 앞 단계는 id 만 읽는다.
     */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select rt from RefreshToken rt where rt.id = :id")
    Optional<RefreshToken> findByIdForUpdate(@Param("id") Long id);

    /** 잠그지 않고 유예 중인 이전 토큰의 행을 찾는다(재인증 확인용). */
    @Query("select rt from RefreshToken rt where rt.previousToken = :token and rt.previousValidUntil > :now")
    Optional<RefreshToken> findByPreviousToken(@Param("token") String token, @Param("now") Date now);

    /**
     * 최근 사용 순. 기기 수 상한을 넘으면 뒤쪽(오래 안 쓴 기기)부터 지운다.
     * 잠금 읽기로 최신 커밋 행을 본다. 일반 읽기는 트랜잭션 첫 조회 때의 스냅숏이라
     * 앞서 줄 서 있던 로그인이 넣은 행을 못 보고 상한을 넘긴다(REPEATABLE READ).
     */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    List<RefreshToken> findAllByMemberIdOrderByUpdatedAtDescIdDesc(Long memberId);

    /**
     * 로그인 시작에서 회원 행을 잠가 같은 회원의 로그인을 줄 세운다.
     * 이 잠금이 없으면 만료 행 범위 삭제의 갭 잠금과 새 행 insert가 서로 엇갈려 첫 로그인 동시 요청이 교착된다.
     */
    @Query(value = "select id from member where id = :id for update", nativeQuery = true)
    Long lockMember(@Param("id") Long id);

    /**
     * lockMember 와 같은 잠금을 걸고 그 순간 커밋된 세션 번호를 돌려준다(모든 기기 로그아웃 #351).
     * 일반 읽기는 트랜잭션 스냅숏이라 그 사이 올라간 번호를 못 볼 수 있다.
     */
    @Query(value = "select session_version from member where id = :id for update", nativeQuery = true)
    Integer lockSessionVersion(@Param("id") Long id);

    boolean existsByMemberId(Long memberId);

    boolean existsByToken(String token);

    @Modifying(clearAutomatically = true, flushAutomatically = true)
    @Query("delete from RefreshToken rt where rt.memberId = :memberId and rt.expiredAt < :now")
    int deleteExpiredByMemberId(@Param("memberId") Long memberId, @Param("now") Date now);

    @Modifying(clearAutomatically = true, flushAutomatically = true)
    @Query("delete from RefreshToken rt where rt.memberId = :memberId")
    void deleteAllByMemberId(@Param("memberId") Long memberId);

    /** 잠그지 않고 찾는다(탈퇴 재인증 확인용). */
    Optional<RefreshToken> findByToken(String token);
}
