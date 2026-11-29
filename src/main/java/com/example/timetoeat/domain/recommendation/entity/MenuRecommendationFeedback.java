package com.example.timetoeat.domain.recommendation.entity;

import com.example.timetoeat.global.util.BaseTimeEntity;
import jakarta.persistence.*;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;
import org.hibernate.annotations.ColumnDefault;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;

/** 추천 피드백(#356). 같은 (추천, 종류, 코드)는 한 행. 스키마: db/menu_recommendation.sql */
@Getter
@Entity
@Table(name = "menu_recommendation_feedback",
        uniqueConstraints = @UniqueConstraint(name = "uk_mrf_reco_type_code",
                columnNames = {"recommendation_id", "type", "code"}),
        indexes = @Index(name = "idx_mrf_member_type_created", columnList = "member_id, type, created_at"))
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class MenuRecommendationFeedback extends BaseTimeEntity {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "recommendation_id", nullable = false)
    private Long recommendationId;

    @Column(name = "member_id", nullable = false)
    private Long memberId;

    @Enumerated(EnumType.STRING)
    @JdbcTypeCode(SqlTypes.VARCHAR)
    @Column(nullable = false, length = 24)
    private FeedbackType type;

    /** GOOD·BAD 는 '' */
    @ColumnDefault("''")
    @Column(nullable = false, length = 16)
    private String code;

    @Column(length = 100)
    private String label;

    public MenuRecommendationFeedback(Long recommendationId, Long memberId, FeedbackType type, String code, String label) {
        this.recommendationId = recommendationId;
        this.memberId = memberId;
        this.type = type;
        this.code = code == null ? "" : code;
        this.label = label;
    }
}
