package com.example.timetoeat.domain.article.entity;

import com.example.timetoeat.domain.article.dto.ai.FoodCandidate;
import com.example.timetoeat.domain.article.dto.ai.MealExtraCandidate;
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
 * 사진 인식이 내놓은 상위 후보(최대 3개), 인식 작업 상태, 글쓴이의 선택. 글 하나에 한 행.
 * 운영 DB 표는 db/meal_suggestion.sql 로 만들고 db/meal_suggestion_manual.sql·db/meal_suggestion_extras.sql 로 열을 더한다(ddl-auto=validate).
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

    /** 같이 먹었을 수 있는 메뉴 후보(사진 인식 items 중 대표와 다른 코드, 최대 5개). 글쓴이가 고르기 전에는 기록이 아니다. */
    @Convert(converter = MealExtraCandidatesConverter.class)
    @Column(name = "extra_candidates_json", nullable = false, length = 1000)
    private List<MealExtraCandidate> extraCandidates = List.of();

    // 값이 늘 때마다 ALTER 하지 않도록 ENUM 대신 VARCHAR(article.upload_method 와 같은 방식)
    @Enumerated(EnumType.STRING)
    @JdbcTypeCode(SqlTypes.VARCHAR)
    @Column(name = "status", nullable = false, length = 16)
    private MealSuggestionStatus status;

    @Column(name = "chosen_code", length = 16)
    private String chosenCode;

    @Enumerated(EnumType.STRING)
    @JdbcTypeCode(SqlTypes.VARCHAR)
    @Column(name = "analysis_status", nullable = false, length = 16)
    private MealAnalysisStatus analysisStatus;

    /** 글쓴이가 고르거나 "다 아니에요"를 누를 때마다 1씩 오른다. 다른 기기에서 먼저 바꿨는지 알 때 쓴다. */
    @Column(name = "revision", nullable = false)
    private int revision;

    /** 후보를 만든 food-clip 의 model_version. 예전 food-ai·직접 고른 글은 null. 응답에는 내보내지 않는다(버전별 채택률 집계용). */
    @Column(name = "model_version", length = 120)
    private String modelVersion;

    // 행 잠금(MealSuggestionRepository.lockByArticleId)을 거치지 않은 쓰기가 남의 선택을 덮지 못하게 한다
    @Version
    @Column(name = "version", nullable = false)
    private long version;

    private MealSuggestion(Article article, List<FoodCandidate> candidates, List<MealExtraCandidate> extraCandidates,
                           MealAnalysisStatus analysisStatus) {
        this.article = Objects.requireNonNull(article);
        this.candidates = List.copyOf(candidates);
        this.extraCandidates = List.copyOf(extraCandidates);
        this.status = MealSuggestionStatus.PENDING;
        this.analysisStatus = Objects.requireNonNull(analysisStatus);
    }

    /** 인식이 끝나 후보가 나왔다(없을 수도 있다). */
    public static MealSuggestion pending(Article article, List<FoodCandidate> candidates) {
        return pending(article, candidates, List.of());
    }

    /** 인식이 끝나 대표 후보와 같이 먹었을 수 있는 메뉴 후보가 나왔다(둘 다 없을 수도 있다). */
    public static MealSuggestion pending(Article article, List<FoodCandidate> candidates,
                                         List<MealExtraCandidate> extraCandidates) {
        return new MealSuggestion(article, candidates, extraCandidates, MealAnalysisStatus.SUCCEEDED);
    }

    /** 인식 작업을 막 시작하거나 기다리는 중. 후보는 아직 없다. */
    public static MealSuggestion analyzing(Article article, MealAnalysisStatus analysisStatus) {
        return new MealSuggestion(article, List.of(), List.of(), analysisStatus);
    }

    /** 인식 기록이 없는 글(예전 글, 인식 꺼짐)에 글쓴이가 직접 고를 때. */
    public static MealSuggestion manual(Article article) {
        return new MealSuggestion(article, List.of(), List.of(), MealAnalysisStatus.SKIPPED);
    }

    /** 작업 상태를 바꾼다. 이미 끝난(SUCCEEDED) 작업은 늦게 온 중간 상태로 되돌리지 않는다. */
    public boolean moveAnalysis(MealAnalysisStatus next) {
        if (!analysisStatus.canMoveTo(next)) return false;
        this.analysisStatus = next;
        return true;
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

    /** 후보를 만든 모델 버전을 남긴다. 글쓴이가 처리한 뒤에는 그때 본 후보의 버전을 그대로 둔다. */
    public void recordModelVersion(String version) {
        if (isSettledByAuthor()) return;
        this.modelVersion = version;
    }

    /**
     * 같이 먹었을 수 있는 메뉴 후보를 바꾼다. 글쓴이가 아직 대표를 정하지 않았으면 늘 바꾼다.
     * 이미 정했으면 비어 있을 때만 채운다(먼저 고른 뒤에 인식이 끝난 경우). 고른 뒤 다시 온 같은 사진 결과가 화면을 흔들지 않게 한다.
     */
    public void refreshExtraCandidates(List<MealExtraCandidate> next) {
        if (isSettledByAuthor() && !extraCandidates.isEmpty()) return;
        this.extraCandidates = List.copyOf(next);
    }

    public Optional<MealExtraCandidate> findExtraCandidate(String code) {
        return extraCandidates.stream().filter(c -> c.code().equals(code)).findFirst();
    }

    /** 글쓴이가 같이 먹은 메뉴 목록을 바꿨다. 다른 기기의 낡은 화면이 덮어쓰지 못하게 revision 을 올린다. */
    public void markExtrasChanged() {
        this.revision++;
    }

    public Optional<FoodCandidate> findCandidate(String code) {
        return candidates.stream().filter(c -> c.code().equals(code)).findFirst();
    }

    /** 후보에서 골랐든 메뉴 목록에서 직접 골랐든 같다. */
    public void confirm(String code) {
        this.status = MealSuggestionStatus.CONFIRMED;
        this.chosenCode = code;
        this.revision++;
    }

    /**
     * 글 사진이 바뀌었다. 옛 사진의 후보와 글쓴이 선택을 버리고 새 사진 인식을 기다린다.
     * 이미 끝난(SUCCEEDED) 작업도 다시 PENDING 으로 돌린다(새 작업이라서). revision 을 올려 열린 화면이 낡은 값을 저장하지 못하게 한다.
     */
    public void resetForNewPhoto() {
        this.candidates = List.of();
        this.modelVersion = null;
        this.extraCandidates = List.of();
        this.status = MealSuggestionStatus.PENDING;
        this.chosenCode = null;
        this.analysisStatus = MealAnalysisStatus.PENDING;
        this.revision++;
    }

    public void dismiss() {
        this.status = MealSuggestionStatus.DISMISSED;
        this.chosenCode = null;
        this.revision++;
    }
}
