package com.example.timetoeat.domain.terms.entity;

import com.example.timetoeat.domain.member.entity.MemberEntity;
import jakarta.persistence.*;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;

import java.time.LocalDateTime;

import static jakarta.persistence.FetchType.LAZY;

/**
 * 동의 기록 한 줄. 고치지 않고 바뀔 때마다 새 줄을 쌓는다(언제 어떤 버전에 동의·철회했는지 남긴다).
 * 항목별 지금 상태는 그 항목의 마지막 줄이다. 스키마: db/member_consent.sql
 */
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
@Table(name = "member_agreement",
        indexes = @Index(name = "idx_member_agreement_member_type", columnList = "member_id, terms_type, id"))
@Entity
public class MemberAgreement {

    @Id @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @ManyToOne(fetch = LAZY, optional = false)
    @JoinColumn(name = "member_id", nullable = false)
    private MemberEntity member;

    // MySQL ENUM 이 아니라 VARCHAR. 항목을 더할 때 열 정의를 바꾸지 않아도 된다.
    @Enumerated(EnumType.STRING)
    @org.hibernate.annotations.JdbcTypeCode(org.hibernate.type.SqlTypes.VARCHAR)
    @Column(name = "terms_type", nullable = false, length = 30)
    private TermsType termsType;

    @Column(name = "terms_version", nullable = false, length = 20)
    private String termsVersion;

    @Column(name = "agreed", nullable = false)
    private boolean agreed;

    @Column(name = "created_at", nullable = false, updatable = false)
    private LocalDateTime createdAt;

    public MemberAgreement(MemberEntity member, TermsType termsType, String termsVersion, boolean agreed,
                           LocalDateTime createdAt) {
        this.member = member;
        this.termsType = termsType;
        this.termsVersion = termsVersion;
        this.agreed = agreed;
        this.createdAt = createdAt;
    }

    /** 지금 버전에 동의한 상태인지 */
    public boolean agreesToCurrent() {
        return agreed && termsType.getVersion().equals(termsVersion);
    }
}
