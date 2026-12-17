package com.example.timetoeat.domain.article.entity;

import com.example.timetoeat.global.util.BaseTimeEntity;
import jakarta.persistence.*;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.annotations.OnDelete;
import org.hibernate.annotations.OnDeleteAction;
import org.hibernate.type.SqlTypes;

import java.util.Objects;

/**
 * 글쓴이가 확인한 "같이 먹은 메뉴"(대표 메뉴 말고). 글 하나에 여러 행, 같은 코드는 한 번.
 * 회원별로 두지 않는다. 그 글의 meal_log 가 있는 회원(글쓴이·태그를 수락한 사람)이 같이 먹은 것으로 본다.
 * 운영 DB 표는 db/meal_extra.sql 로 만든다(ddl-auto=validate). 글을 지우면 같이 지워진다.
 */
@Getter
@Entity
@Table(
        name = "meal_extra",
        uniqueConstraints = @UniqueConstraint(name = "uk_meal_extra_article_code", columnNames = {"article_id", "code"}),
        indexes = @Index(name = "idx_meal_extra_code", columnList = "code")
)
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class MealExtra extends BaseTimeEntity {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "article_id", nullable = false, foreignKey = @ForeignKey(name = "fk_meal_extra_article"))
    @OnDelete(action = OnDeleteAction.CASCADE)
    private Article article;

    @Column(name = "code", nullable = false, length = 16)
    private String code;

    @Column(name = "label", nullable = false, length = 100)
    private String label;

    // 값이 늘 때 ALTER 하지 않도록 ENUM 대신 VARCHAR(meal_suggestion.status 와 같은 방식)
    @Enumerated(EnumType.STRING)
    @JdbcTypeCode(SqlTypes.VARCHAR)
    @Column(name = "kind", nullable = false, length = 8)
    private MealExtraKind kind;

    public MealExtra(Article article, String code, String label, MealExtraKind kind) {
        this.article = Objects.requireNonNull(article);
        this.code = Objects.requireNonNull(code);
        this.label = Objects.requireNonNull(label);
        this.kind = Objects.requireNonNull(kind);
    }
}
