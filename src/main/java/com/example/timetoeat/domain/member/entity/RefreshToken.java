package com.example.timetoeat.domain.member.entity;

import com.example.timetoeat.global.util.BaseTimeEntity;
import com.example.timetoeat.global.util.Sha256;
import jakarta.persistence.*;
import lombok.AccessLevel;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.NoArgsConstructor;

import java.time.Instant;
import java.util.Date;

@Builder
@AllArgsConstructor
@NoArgsConstructor(access = AccessLevel.PROTECTED)
// 회원 한 명이 여러 기기(휴대폰·PC, 시연 계정을 여러 심사위원이 함께 씀)에서 로그인할 수 있게 기기마다 한 행을 둔다.
@Table(name = "refresh_token", indexes = {
        @Index(name = "idx_refresh_token_member", columnList = "member_id"),
        @Index(name = "idx_refresh_token_previous", columnList = "previous_token"),
        @Index(name = "idx_refresh_token_previous_hash", columnList = "previous_token_hash")},
        uniqueConstraints = @UniqueConstraint(name = "uk_refresh_token_hash", columnNames = "token_hash"))
@Entity
public class RefreshToken extends BaseTimeEntity {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "member_id", nullable = false)
    private Long memberId;

    /**
     * 토큰 원문. 해시 저장으로 옮기는 동안만 쓴다(#653). 1단계는 원문과 해시를 함께 쓰고, 2단계부터 원문은 null 이다.
     * 원문이 있으면 원문으로 맞춰 본다. 이전 버전 서버는 원문만 바꾸고 해시는 그대로 두기 때문이다(겹치기 배포).
     */
    @Column(unique = true, length = 512)
    private String token;

    /** 토큰의 SHA-256(소문자 16진수 64자). DB 만 새어 나가도 이 값으로는 갱신할 수 없다. */
    @Column(name = "token_hash", length = 64)
    private String tokenHash;

    /**
     * 지금 토큰을 서버 키로 암호화한 값(AES-GCM). 유예 중인 앞 토큰으로 온 갱신에 지금 토큰을 다시 주려고 둔다.
     * 회전할 때만 쓴다. 해시로는 원문을 되찾을 수 없어서 필요하다.
     */
    @Column(name = "token_cipher", length = 1024)
    private String tokenCipher;

    @Column(nullable = false)
    private Date expiredAt;

    @Column(nullable = false, columnDefinition = "BOOLEAN DEFAULT FALSE")
    private boolean revoked;

    /**
     * 바로 앞 회전에서 바뀐 토큰. 갱신 응답이 브라우저에 닿지 못하면 쿠키에 이 값이 남는다.
     * {@link #previousValidUntil} 전까지는 이 토큰으로 온 갱신도 이 기기로 본다(회전 유예).
     * 회전과 같은 트랜잭션에서 쓰므로 서버가 다시 떠도, 서버가 두 대여도 같다.
     */
    @Column(name = "previous_token", length = 512)
    private String previousToken;

    @Column(name = "previous_token_hash", length = 64)
    private String previousTokenHash;

    @Column(name = "previous_valid_until")
    private Date previousValidUntil;

    public static RefreshToken create(Long memberId, String token, Date expiredAt) {
        return create(memberId, token, expiredAt, true);
    }

    /** keepRaw 가 false 면 원문은 남기지 않고 해시만 남긴다. */
    public static RefreshToken create(Long memberId, String token, Date expiredAt, boolean keepRaw) {
        return RefreshToken.builder()
                .memberId(memberId)
                .token(keepRaw ? token : null)
                .tokenHash(Sha256.hex(token))
                .expiredAt(expiredAt)
                .revoked(false)
                .build();
    }

    public Long getId() { return id; }

    public Long getMemberId() { return memberId; }

    public String getToken() { return token; }

    public boolean isExpired() { return Instant.now().isAfter(expiredAt.toInstant()); }

    public boolean isRevoked() { return revoked; }

    public void revoke() { this.revoked = true; }

    public Date getExpiredAt() { return expiredAt; }

    public String getPreviousToken() { return previousToken; }

    public String getTokenHash() { return tokenHash; }

    public String getPreviousTokenHash() { return previousTokenHash; }

    public String getTokenCipher() { return tokenCipher; }

    /** 쿠키 토큰이 이 행의 지금 토큰인지. 원문이 있으면 원문으로, 없으면 해시로 본다. */
    public boolean isCurrent(String presented) {
        return matches(token, tokenHash, presented);
    }

    /** 쿠키 토큰이 이 행의 바로 앞 토큰인지(유예 시간은 보지 않음). */
    public boolean isPrevious(String presented) {
        return matches(previousToken, previousTokenHash, presented);
    }

    private static boolean matches(String raw, String hash, String presented) {
        if (presented == null) return false;
        if (raw != null) return raw.equals(presented);
        return hash != null && hash.equals(Sha256.hex(presented));
    }

    public Date getPreviousValidUntil() { return previousValidUntil; }

    /**
     * 새 토큰으로 바꾼다. 지금 토큰은 previousValidUntil 까지 유예로 남긴다.
     * previousValidUntil 이 null 이면(유예 끔) 이전 토큰을 남기지 않는다.
     */
    public void rotate(String newToken, Date newExpiredAt, Date previousValidUntil) {
        rotate(newToken, null, newExpiredAt, previousValidUntil, true);
    }

    /**
     * 새 토큰으로 바꾼다. newCipher 는 새 토큰을 서버 키로 암호화한 값이다.
     * keepRaw 가 false 면 지금 토큰·앞 토큰 원문을 지우고 해시만 남긴다.
     * 앞 토큰 해시는 원문이 있으면 원문에서 다시 구한다. 이전 버전 서버가 회전한 행은 해시가 옛 값일 수 있다.
     */
    public void rotate(String newToken, String newCipher, Date newExpiredAt, Date previousValidUntil, boolean keepRaw) {
        boolean keepPrevious = previousValidUntil != null;
        String currentHash = this.token != null ? Sha256.hex(this.token) : this.tokenHash;
        this.previousToken = keepPrevious && keepRaw ? this.token : null;
        this.previousTokenHash = keepPrevious ? currentHash : null;
        this.previousValidUntil = previousValidUntil;
        this.token = keepRaw ? newToken : null;
        this.tokenHash = Sha256.hex(newToken);
        this.tokenCipher = newCipher;
        this.expiredAt = newExpiredAt;
        this.revoked = false;
    }
}
