package com.example.timetoeat.domain.article.entity;

import com.example.timetoeat.domain.article.dto.ai.FoodCandidate;
import com.example.timetoeat.global.util.BaseTimeEntity;
import jakarta.persistence.*;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.annotations.OnDelete;
import org.hibernate.annotations.OnDeleteAction;
import org.hibernate.type.SqlTypes;

import java.util.List;
import java.util.Objects;
import java.util.Optional;

/**
 * 사진 인식이 내놓은 상위 후보(최대 3개)와 글쓴이의 선택. 글 하나에 한 행.
 * 운영 DB 표는 db/meal_suggestion.sql 로 만든다(ddl-auto=validate).
 */
@Getter
@Entity
@Table(
        name = "meal_suggestion",
        uniqueConstraints = @UniqueConstraint(name = "uk_meal_suggestion_article", columnNames = "article_id")
)
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class MealSuggestion extends BaseTimeEntity {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "article_id", nullable = false,
            foreignKey = @ForeignKey(name = "fk_meal_suggestion_article"))
    @OnDelete(action = OnDeleteAction.CASCADE)
    private Article article;

    @Convert(converter = MealSuggestionCandidatesConverter.class)
    @Column(name = "candidates_json", nullable = false, length = 1000)
    private List<FoodCandidate> candidates;

    // 값이 늘 때마다 ALTER 하지 않도록 ENUM 대신 VARCHAR(article.upload_method 와 같은 방식)
    @Enumerated(EnumType.STRING)
    @JdbcTypeCode(SqlTypes.VARCHAR)
    @Column(name = "status", nullable = false, length = 16)
    private MealSuggestionStatus status;

    @Column(name = "chosen_code", length = 16)
    private String chosenCode;

    // 행 잠금(MealSuggestionRepository.lockByArticleId)을 거치지 않은 쓰기가 남의 선택을 덮지 못하게 한다
    @Version
    @Column(name = "version", nullable = false)
    private long version;

    private MealSuggestion(Article article, List<FoodCandidate> candidates) {
        this.article = Objects.requireNonNull(article);
        this.candidates = List.copyOf(candidates);
        this.status = MealSuggestionStatus.PENDING;
    }

    public static MealSuggestion pending(Article article, List<FoodCandidate> candidates) {
        return new MealSuggestion(article, candidates);
    }

    /** 글쓴이가 이미 고르거나 거절했으면 true. 이때는 다시 추론해도 바꾸지 않는다. */
    public boolean isSettledByAuthor() {
        return status != MealSuggestionStatus.PENDING;
    }

    /** 추론 결과로 후보를 바꾼다. 글쓴이가 처리한 뒤에는 무시한다. */
    public void refreshCandidates(List<FoodCandidate> newCandidates) {
        if (isSettledByAuthor()) return;
        this.candidates = List.copyOf(newCandidates);
    }

    public Optional<FoodCandidate> findCandidate(String code) {
        return candidates.stream().filter(c -> c.code().equals(code)).findFirst();
    }

    public void confirm(String code) {
        this.status = MealSuggestionStatus.CONFIRMED;
        this.chosenCode = code;
    }

    public void dismiss() {
        this.status = MealSuggestionStatus.DISMISSED;
        this.chosenCode = null;
    }
}
