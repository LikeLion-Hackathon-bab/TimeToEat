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
@Table(name = "refresh_token", indexes = @Index(name = "idx_refresh_token_member", columnList = "member_id"))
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

    public void refresh(String token, Date expiredAt) {
        this.token = token;
        this.expiredAt = expiredAt;
        this.revoked = false;
    }
}
