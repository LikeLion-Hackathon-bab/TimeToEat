package com.example.timetoeat.domain.merchant.entity;

import com.example.timetoeat.domain.member.entity.MemberEntity;
import com.example.timetoeat.global.util.BaseTimeEntity;
import jakarta.persistence.*;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;

import static jakarta.persistence.FetchType.LAZY;

/** 가맹점 직원(#355). 일반 회원 계정에 가맹점을 붙인다. 한 회원은 한 가맹점에만 속한다. */
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
@Entity
@Table(name = "merchant_staff",
        uniqueConstraints = @UniqueConstraint(name = "uk_merchant_staff_member", columnNames = "member_id"))
public class MerchantStaff extends BaseTimeEntity {

    @Id @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @ManyToOne(fetch = LAZY, optional = false)
    @JoinColumn(name = "merchant_id", nullable = false)
    private Merchant merchant;

    @ManyToOne(fetch = LAZY, optional = false)
    @JoinColumn(name = "member_id", nullable = false)
    private MemberEntity member;

    public MerchantStaff(Merchant merchant, MemberEntity member) {
        this.merchant = merchant;
        this.member = member;
    }
}
