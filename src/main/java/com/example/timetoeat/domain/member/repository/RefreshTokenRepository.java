package com.example.timetoeat.domain.member.repository;

import com.example.timetoeat.domain.member.entity.RefreshToken;
import com.example.timetoeat.global.util.Sha256;
import jakarta.persistence.LockModeType;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.transaction.annotation.Transactional;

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
    default Optional<Long> findIdByToken(String token) {
        return findIdsByToken(token, Sha256.hex(token)).stream().findFirst();
    }

    /** 잠그지 않고 이 토큰이 바로 앞 토큰인 행 id 를 찾는다. 유예 여부는 행을 잠근 뒤 다시 본다. */
    default List<Long> findIdsByPreviousToken(String token) {
        return findIdsByPreviousToken(token, Sha256.hex(token));
    }

    /**
     * 원문이 있는 행은 원문으로, 원문이 없는 행(해시 저장)은 해시로 찾는다(#653).
     * 원문이 있으면 해시는 보지 않는다. 이전 버전 서버가 회전한 행은 해시가 옛 토큰 값으로 남아 있을 수 있다.
     * 두 조건을 OR 한 문장으로 묶으면 MySQL 이 색인을 못 써 표 전체를 읽는다. 그래서 색인을 타는 두 조회로 나눈다.
     */
    default List<Long> findIdsByToken(String token, String hash) {
        List<Long> raw = findIdsByRawToken(token);
        return raw.isEmpty() ? findIdsByHashOnly(hash) : raw;
    }

    default List<Long> findIdsByPreviousToken(String token, String hash) {
        List<Long> raw = findIdsByRawPreviousToken(token);
        return raw.isEmpty() ? findIdsByPreviousHashOnly(hash) : raw;
    }

    @Query("select rt.id from RefreshToken rt where rt.token = :token")
    List<Long> findIdsByRawToken(@Param("token") String token);

    @Query("select rt.id from RefreshToken rt where rt.tokenHash = :hash and rt.token is null")
    List<Long> findIdsByHashOnly(@Param("hash") String hash);

    @Query("select rt.id from RefreshToken rt where rt.previousToken = :token")
    List<Long> findIdsByRawPreviousToken(@Param("token") String token);

    @Query("select rt.id from RefreshToken rt where rt.previousTokenHash = :hash and rt.previousToken is null")
    List<Long> findIdsByPreviousHashOnly(@Param("hash") String hash);

    /**
     * 기기 행 하나를 PK 로 잠근다. 잠금을 기다린 뒤에는 최신 커밋 값을 읽는다(잠금 읽기).
     * 같은 행 객체가 이미 영속성 컨텍스트에 있으면 값을 새로 읽지 않으므로, 앞 단계는 id 만 읽는다.
     */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select rt from RefreshToken rt where rt.id = :id")
    Optional<RefreshToken> findByIdForUpdate(@Param("id") Long id);

    /** 잠그지 않고 유예 중인 이전 토큰의 행을 찾는다(재인증 확인용). */
    default Optional<RefreshToken> findByPreviousToken(String token, Date now) {
        List<RefreshToken> raw = findByRawPreviousToken(token, now);
        return (raw.isEmpty() ? findByPreviousHashOnly(Sha256.hex(token), now) : raw).stream().findFirst();
    }

    @Query("select rt from RefreshToken rt where rt.previousToken = :token and rt.previousValidUntil > :now")
    List<RefreshToken> findByRawPreviousToken(@Param("token") String token, @Param("now") Date now);

    @Query("select rt from RefreshToken rt where rt.previousTokenHash = :hash and rt.previousToken is null"
            + " and rt.previousValidUntil > :now")
    List<RefreshToken> findByPreviousHashOnly(@Param("hash") String hash, @Param("now") Date now);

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

    default boolean existsByToken(String token) {
        return !findIdsByToken(token, Sha256.hex(token)).isEmpty();
    }

    @Modifying(clearAutomatically = true, flushAutomatically = true)
    @Query("delete from RefreshToken rt where rt.memberId = :memberId and rt.expiredAt < :now")
    int deleteExpiredByMemberId(@Param("memberId") Long memberId, @Param("now") Date now);

    @Modifying(clearAutomatically = true, flushAutomatically = true)
    @Query("delete from RefreshToken rt where rt.memberId = :memberId")
    void deleteAllByMemberId(@Param("memberId") Long memberId);

    /**
     * 남은 원문을 지운다(#653 2단계). 해시는 원문에서 다시 구한 뒤 원문을 비운다(원문 우선 규칙과 같음).
     * 1단계 서버는 원문이 없는 행도 해시로 찾으므로, 1단계 서버가 떠 있어도 안전하다.
     * where 가 원문 열 색인(유일 키·idx_refresh_token_previous)만 타서, 지울 것이 없으면 빈 구간만 본다.
     */
    @Transactional
    @Modifying(clearAutomatically = true, flushAutomatically = true)
    @Query(value = "update refresh_token set token_hash = sha2(token, 256), token = null where token is not null",
            nativeQuery = true)
    int clearRawTokens();

    @Transactional
    @Modifying(clearAutomatically = true, flushAutomatically = true)
    @Query(value = "update refresh_token set previous_token_hash = sha2(previous_token, 256), previous_token = null"
            + " where previous_token is not null", nativeQuery = true)
    int clearRawPreviousTokens();

    /** 잠그지 않고 찾는다(탈퇴 재인증 확인용). */
    default Optional<RefreshToken> findByToken(String token) {
        return findIdByToken(token).flatMap(this::findById);
    }
}
