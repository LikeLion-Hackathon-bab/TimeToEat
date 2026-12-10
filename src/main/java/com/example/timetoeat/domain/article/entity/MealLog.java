package com.example.timetoeat.domain.article.entity;

import com.example.timetoeat.domain.member.entity.MemberEntity;
import com.example.timetoeat.global.util.BaseTimeEntity;
import jakarta.persistence.*;
import lombok.AccessLevel;
import lombok.Builder;
import lombok.Getter;
import lombok.NoArgsConstructor;
import org.hibernate.annotations.OnDelete;
import org.hibernate.annotations.OnDeleteAction;

import java.time.Instant;
import java.util.Objects;

@Getter
@Entity
@Table(
        name = "meal_log",
        uniqueConstraints = @UniqueConstraint(
                name = "uk_meal_article_member", columnNames = {"article_id","member_id"}
        ),
        indexes = {
                @Index(name="idx_meal_member_ts", columnList="member_id, ts_utc"),
                @Index(name="idx_meal_article", columnList="article_id"),
                @Index(name="idx_meal_code", columnList="code"),
                // 개인 추천 "최근 2주 먹은 사람 수"(MealLogRepository.countEatersSince)가 색인만 읽고 끝나게 한다
                @Index(name="idx_meal_ts_conf", columnList="ts_utc, confidence, code, member_id")
        }
)
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class MealLog extends BaseTimeEntity {

    /** 글쓴이가 직접 고르거나 확인한 메뉴의 신뢰도. 사진 인식 추정값은 이보다 작다. */
    public static final double CONFIRMED_CONFIDENCE = 1.0;
    /** 사진 인식 추정값의 상한. 아주 확실한 사진이 1.0 으로 와도 확인된 기록과 섞이지 않게 한다. */
    public static final double MAX_INFERRED_CONFIDENCE = 0.999;

    /** 사진 인식 추정값을 0 ~ MAX_INFERRED_CONFIDENCE 로 자른다. */
    public static double inferredConfidence(double raw) {
        if (Double.isNaN(raw)) return 0.0;
        return Math.max(0.0, Math.min(MAX_INFERRED_CONFIDENCE, raw));
    }

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "article_id", nullable = false)
    @OnDelete(action = OnDeleteAction.CASCADE)
    private Article article;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "member_id", nullable = false)
    private MemberEntity member;

    @Column(nullable = false, length = 16)
    private String code;

    @Column(nullable = false, length = 100)
    private String label;

    @Column(nullable = false)
    private double confidence;

    // 섭취 시각(UTC)
    @Column(name = "ts_utc", nullable = false)
    private Instant tsUtc;

    @Builder
    private MealLog(Article article, MemberEntity member, String code, String label, double confidence, Instant tsUtc) {
        this.article = Objects.requireNonNull(article);
        this.member  = Objects.requireNonNull(member);
        this.code = Objects.requireNonNull(code);
        this.label = Objects.requireNonNull(label);
        this.confidence = confidence;
        this.tsUtc = Objects.requireNonNull(tsUtc);
    }

    public void update(String code, String label, double confidence, Instant tsUtc) {
        this.code = code;
        this.label = label;
        this.confidence = confidence;
        this.tsUtc = tsUtc;
    }
}
