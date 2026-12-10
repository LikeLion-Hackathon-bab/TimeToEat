package com.example.timetoeat.domain.referral.entity;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Index;
import jakarta.persistence.Table;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;

import java.time.LocalDateTime;

/**
 * 초대 코드를 등록한 카카오 계정의 HMAC 값. 회원과 잇지 않는다.
 * 탈퇴 뒤 같은 카카오 계정으로 다시 가입해 초대 보상을 또 받지 못하게 한다(#354). 1년 지나면 지운다.
 * 행은 ReferralIdentityGuard 가 INSERT IGNORE 로 넣는다. 이 엔티티는 표 정의(시험 DB 생성·validate)용이다.
 * created_at 색인: 1년 지난 행 정리 DELETE 가 표 전체를 훑고 잠그지 않게 한다(db/referral_identity_created_index.sql).
 */
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
@Entity
@Table(name = "referral_identity", indexes = @Index(name = "idx_referral_identity_created", columnList = "created_at"))
public class ReferralIdentity {

    @Id
    @Column(name = "identity_hash", length = 64, nullable = false)
    private String identityHash;

    @Column(name = "created_at", nullable = false)
    private LocalDateTime createdAt;
}
