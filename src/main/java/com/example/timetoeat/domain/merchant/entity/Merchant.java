package com.example.timetoeat.domain.merchant.entity;

import com.example.timetoeat.global.util.BaseTimeEntity;
import jakarta.persistence.*;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;

/** 쿠폰을 받아 주는 가맹점(#355). 관리 화면이 없어 SQL 로 등록한다(db/coupon_redemption.sql). */
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
@Entity
@Table(name = "merchant")
public class Merchant extends BaseTimeEntity {

    @Id @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "name", nullable = false, length = 100)
    private String name;

    public Merchant(String name) { this.name = name; }
}
