package com.example.timetoeat.domain.merchant.entity;

import com.example.timetoeat.global.util.BaseTimeEntity;
import jakarta.persistence.*;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.annotations.OnDelete;
import org.hibernate.annotations.OnDeleteAction;
import org.hibernate.type.SqlTypes;

import java.time.LocalDateTime;

/**
 * 사장님 가게 신청(#805). 운영자가 사업자등록증 사진과 전화로 확인한 뒤 승인한다.
 * 사업자등록번호는 원문을 두지 않고 서버 비밀값 HMAC 과 끝 4자리만 둔다(같은 번호로 여러 번 신청했는지만 알 수 있다).
 * 등록증 사진 주소는 결정 뒤 30일이 지나면 지운다(OwnerDocumentSweeper). 사장님 약관 동의 버전·시각도 여기에 남긴다.
 * 열 형식은 db/owner_web.sql 과 같다.
 */
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
@Entity
@Table(name = "owner_application", indexes = {
        @Index(name = "idx_owner_application_member", columnList = "member_id, id"),
        @Index(name = "idx_owner_application_status", columnList = "status, id"),
        @Index(name = "idx_owner_application_business", columnList = "business_number_hash"),
        @Index(name = "idx_owner_application_decided", columnList = "decided_at")
})
public class OwnerApplication extends BaseTimeEntity {

    @Id @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "member_id", nullable = false)
    private Long memberId;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "merchant_id", nullable = false, foreignKey = @ForeignKey(name = "fk_owner_application_merchant"))
    @OnDelete(action = OnDeleteAction.CASCADE)
    private Merchant merchant;

    @Column(name = "business_number_hash", nullable = false, length = 64)
    private String businessNumberHash;

    @Column(name = "business_number_last4", nullable = false, length = 4)
    private String businessNumberLast4;

    /** 등록증 사진의 비공개 저장소 키(owner-docs/{회원번호}/...). 공개 주소를 남기지 않는다 */
    @Column(name = "certificate_image_key", length = 200)
    private String certificateImageKey;

    @Column(name = "certificate_purged_at")
    private LocalDateTime certificatePurgedAt;

    /** 국세청 상태 조회 결과. 키가 없어 보지 않았으면 UNCHECKED */
    @Column(name = "business_status", nullable = false, length = 16)
    private String businessStatus;

    // 신청할 때 적은 가게 값(#819). 거절 뒤 다시 신청하면 가게 줄은 새 값으로 바뀌지만 지난 신청은 이 값을 보인다
    @Column(name = "submitted_name", nullable = false, length = 100)
    private String submittedName;

    @Column(name = "submitted_address", length = 200)
    private String submittedAddress;

    @Column(name = "submitted_phone", length = 20)
    private String submittedPhone;

    @Column(name = "submitted_kakao_place_url", length = 100)
    private String submittedKakaoPlaceUrl;

    @Column(name = "terms_version", nullable = false, length = 20)
    private String termsVersion;

    @Enumerated(EnumType.STRING)
    @JdbcTypeCode(SqlTypes.VARCHAR)
    @Column(name = "status", nullable = false, length = 16)
    private OwnerApplicationStatus status;

    @Column(name = "decision_reason", length = 300)
    private String decisionReason;

    @Column(name = "decided_at")
    private LocalDateTime decidedAt;

    @Column(name = "decided_by")
    private Long decidedBy;

    public OwnerApplication(Long memberId, Merchant merchant, String businessNumberHash, String businessNumberLast4,
                            String certificateImageKey, String businessStatus, String termsVersion) {
        this.memberId = memberId;
        this.merchant = merchant;
        this.submittedName = merchant.getName();
        this.submittedAddress = merchant.getAddress();
        this.submittedPhone = merchant.getPhone();
        this.submittedKakaoPlaceUrl = merchant.getKakaoPlaceUrl();
        this.businessNumberHash = businessNumberHash;
        this.businessNumberLast4 = businessNumberLast4;
        this.certificateImageKey = certificateImageKey;
        this.businessStatus = businessStatus;
        this.termsVersion = termsVersion;
        this.status = OwnerApplicationStatus.PENDING;
    }

    public boolean isPending() { return status == OwnerApplicationStatus.PENDING; }

    public void decide(boolean approve, String reason, Long adminId, LocalDateTime now) {
        this.status = approve ? OwnerApplicationStatus.APPROVED : OwnerApplicationStatus.REJECTED;
        this.decisionReason = reason;
        this.decidedBy = adminId;
        this.decidedAt = now;
    }
}
