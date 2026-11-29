package com.example.timetoeat.domain.preference.entity;

import com.example.timetoeat.domain.member.entity.MemberEntity;
import jakarta.persistence.*;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;

import static jakarta.persistence.FetchType.LAZY;

/**
 * 온보딩·프로필 수정에서 사용자가 직접 입력한 좋아하는/싫어하는 음식. food_code 선택지에 없는 자유 입력이라
 * member_food_preference(food_code FK)와 따로 둔다. 알레르기는 {@link MemberCustomAllergy}. 스키마: db/member_custom_food.sql
 */
@Getter
@Entity
@Table(name = "member_custom_food",
        indexes = @Index(name = "idx_mcf_member_type", columnList = "member_id, type"))
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class MemberCustomFood {

    /** 칸(LIKE·DISLIKE)마다 최대 개수 */
    public static final int MAX_COUNT = 10;
    public static final int MAX_LENGTH = 20;

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @ManyToOne(fetch = LAZY, optional = false)
    @JoinColumn(name = "member_id", nullable = false)
    private MemberEntity member;

    /** LIKE 또는 DISLIKE. MySQL ENUM 대신 VARCHAR로 둔다(db/notification_type_varchar.sql 과 같은 이유). */
    @Enumerated(EnumType.STRING)
    @JdbcTypeCode(SqlTypes.VARCHAR)
    @Column(name = "type", nullable = false, length = 16)
    private PreferenceType type;

    @Column(nullable = false, length = MAX_LENGTH)
    private String label;

    /** 입력 순서를 보존한다. */
    @Column(name = "sort_order", nullable = false)
    private int sortOrder;

    public MemberCustomFood(MemberEntity member, PreferenceType type, String label, int sortOrder) {
        if (type != PreferenceType.LIKE && type != PreferenceType.DISLIKE) {
            throw new IllegalArgumentException("직접 입력 음식은 LIKE·DISLIKE만: " + type);
        }
        this.member = member;
        this.type = type;
        this.label = label;
        this.sortOrder = sortOrder;
    }
}
