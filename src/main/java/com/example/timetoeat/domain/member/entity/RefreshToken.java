package com.example.timetoeat.domain.member.entity;

import com.example.timetoeat.global.util.BaseTimeEntity;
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
        @Index(name = "idx_refresh_token_previous", columnList = "previous_token")})
@Entity
public class RefreshToken extends BaseTimeEntity {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "member_id", nullable = false)
    private Long memberId;

    @Column(nullable = false, unique = true, length = 512)
    private String token;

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

    @Column(name = "previous_valid_until")
    private Date previousValidUntil;

    public static RefreshToken create(Long memberId, String token, Date expiredAt) {
        return RefreshToken.builder()
                .memberId(memberId)
                .token(token)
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

    public Date getPreviousValidUntil() { return previousValidUntil; }

    /**
     * 새 토큰으로 바꾼다. 지금 토큰은 previousValidUntil 까지 유예로 남긴다.
     * previousValidUntil 이 null 이면(유예 끔) 이전 토큰을 남기지 않는다.
     */
    public void rotate(String newToken, Date newExpiredAt, Date previousValidUntil) {
        this.previousToken = previousValidUntil == null ? null : this.token;
        this.previousValidUntil = previousValidUntil;
        this.token = newToken;
        this.expiredAt = newExpiredAt;
        this.revoked = false;
    }
}
