package com.example.timetoeat.domain.reward.entity;

import jakarta.persistence.*;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;

/**
 * 보상 재고(#354). 보상 종류(reward_key)마다 줄 수 있는 총수량과 지금까지 준 수량.
 * 행이 없는 보상은 수량 제한이 없다. 수량은 운영자가 SQL 로 넣고 채운다(db/referral_reward.sql).
 */
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
@Entity
@Table(name = "reward_stock")
public class RewardStock {

    public static final String REFERRAL = "REFERRAL";
    public static final String CHALLENGE_WEEK = "CHALLENGE_WEEK";
    public static final String CHALLENGE_MONTH = "CHALLENGE_MONTH";

    @Id
    @Column(name = "reward_key", length = 32)
    private String rewardKey;

    @Column(name = "total_quantity", nullable = false)
    private int totalQuantity;

    @Column(name = "issued_count", nullable = false)
    private int issuedCount;

    public RewardStock(String rewardKey, int totalQuantity, int issuedCount) {
        this.rewardKey = rewardKey;
        this.totalQuantity = totalQuantity;
        this.issuedCount = issuedCount;
    }
}
