package com.example.timetoeat.domain.recommendation.entity;

import com.example.timetoeat.global.util.BaseTimeEntity;
import jakarta.persistence.*;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;
import org.hibernate.annotations.ColumnDefault;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;

import java.time.LocalDateTime;

/**
 * 추천 한 번 = 한 행(#356). 노출 목록(items_json)·선택·피드백을 이 id 에 묶는다.
 * 선택은 식사 기록이 아니다(meal_log 는 식사 인증 때만 생긴다). 스키마: db/menu_recommendation.sql
 */
@Getter
@Entity
@Table(name = "menu_recommendation",
        indexes = @Index(name = "idx_mr_member_created", columnList = "member_id, created_at"))
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class MenuRecommendation extends BaseTimeEntity {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "member_id", nullable = false)
    private Long memberId;

    @Column(name = "request_hash", nullable = false, length = 64)
    private String requestHash;

    @Enumerated(EnumType.STRING)
    @JdbcTypeCode(SqlTypes.VARCHAR)
    @Column(name = "recent_mode", nullable = false, length = 16)
    private RecentMode recentMode;

    /** [{code,label,score,reasons,rank,recent}] */
    @Column(name = "items_json", nullable = false, columnDefinition = "TEXT")
    private String itemsJson;

    @Column(name = "excluded_codes_json", nullable = false, columnDefinition = "TEXT")
    private String excludedCodesJson;

    /** 추천할 때의 근거 표시(#362). 캐시·상세·이력도 이 값을 그대로 준다. 뜻은 MenuRecommendationResponse */
    @ColumnDefault("b'0'")
    @Column(name = "personalized", nullable = false)
    private boolean personalized;

    @ColumnDefault("b'0'")
    @Column(name = "taste_applied", nullable = false)
    private boolean tasteApplied;

    @ColumnDefault("b'0'")
    @Column(name = "allergy_filtered", nullable = false)
    private boolean allergyFiltered;

    @Column(name = "selected_code", length = 16)
    private String selectedCode;

    @Column(name = "selected_label", length = 100)
    private String selectedLabel;

    @Column(name = "selected_at")
    private LocalDateTime selectedAt;

    public MenuRecommendation(Long memberId, String requestHash, RecentMode recentMode, String itemsJson, String excludedCodesJson,
                              boolean personalized, boolean tasteApplied, boolean allergyFiltered) {
        this.memberId = memberId;
        this.requestHash = requestHash;
        this.recentMode = recentMode;
        this.itemsJson = itemsJson;
        this.excludedCodesJson = excludedCodesJson;
        this.personalized = personalized;
        this.tasteApplied = tasteApplied;
        this.allergyFiltered = allergyFiltered;
    }

    /** 다시 고르면 바뀐다(마지막 선택). */
    public void select(String code, String label, LocalDateTime at) {
        this.selectedCode = code;
        this.selectedLabel = label;
        this.selectedAt = at;
    }
}
