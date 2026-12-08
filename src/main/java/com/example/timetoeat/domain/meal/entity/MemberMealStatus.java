package com.example.timetoeat.domain.meal.entity;

import com.example.timetoeat.domain.member.entity.MemberEntity;
import com.example.timetoeat.global.util.BaseTimeEntity;
import jakarta.persistence.*;
import lombok.*;

import java.time.Duration;
import java.time.LocalDateTime;

import static jakarta.persistence.FetchType.LAZY;

@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
@Table(name = "member_meal_status",
        uniqueConstraints = @UniqueConstraint(name = "uk_meal_member", columnNames = "member_id"))
@Entity
public class MemberMealStatus extends BaseTimeEntity {

    @Id @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @OneToOne(fetch = LAZY, optional = false)
    @JoinColumn(name = "member_id", nullable = false)
    private MemberEntity member;

    // 마지막 식사 시각(수동 ON/게시글/태그 시 갱신)
    @Column(name = "last_meal_at")
    private LocalDateTime lastMealAt;

    // 수동 OFF 시각(있으면 이때부터 공복으로 간주)
    @Column(name = "manual_fasting_since")
    private LocalDateTime manualFastingSince;

    @Builder
    private MemberMealStatus(MemberEntity member, LocalDateTime lastMealAt, LocalDateTime manualFastingSince) {
        this.member = member;
        this.lastMealAt = lastMealAt;
        this.manualFastingSince = manualFastingSince;
    }

    public static MemberMealStatus of(MemberEntity member) {
        return MemberMealStatus.builder().member(member).build();
    }

    public void ate(LocalDateTime when) {
        this.lastMealAt = when;
        this.manualFastingSince = null; // 수동 OFF 해제
    }

    public void setManualFasting(LocalDateTime since) {
        // 아직 오지 않은 식사 시각이 남아 있으면 끄는 시각으로 당긴다. 그대로 두면 그 시각이 지나는 순간
        // 켜 둔 배고파보다 식사가 나중이 되어 다시 배불러로 돌아간다(#376).
        if (this.lastMealAt != null && this.lastMealAt.isAfter(since)) {
            this.lastMealAt = since;
        }
        this.manualFastingSince = since;
    }

    /**
     * 토글로 배고파를 켠 시각이 마지막 식사 이후라서, 지금 공복으로 봐야 하는지.
     * 마지막 식사 시각이 아직 오지 않은 미래면(#307 전에 아침 6시에 '아침' 09:00으로 올린 글) 그 식사는 아직
     * 없었던 것으로 보고 켜 둔 값을 따른다. 예전에는 이 경우 토글을 눌러도 계속 배불러로 보였다(#376).
     * 내 상태 조회와 친구 목록이 같은 판정을 쓰도록 여기 둔다.
     */
    public boolean isManuallyFasting(LocalDateTime now) {
        if (manualFastingSince == null) return false;
        if (lastMealAt == null || lastMealAt.isAfter(now)) return true;
        return !manualFastingSince.isBefore(lastMealAt);
    }

    /**
     * now 시각의 공복 판정. 순서: 토글로 켠 공복 → 식사 기록 없음 → 식사 뒤 {@link MealState#FED_WINDOW} 안 → 공복.
     * 내 상태 조회와 친구 목록이 이 결과만 쓴다.
     */
    public MealState stateAt(LocalDateTime now) {
        if (isManuallyFasting(now)) {
            return MealState.fasting(Duration.between(manualFastingSince, now).toMinutes());
        }
        if (lastMealAt == null) {
            return MealState.fasting(0);
        }
        LocalDateTime offAt = lastMealAt.plus(MealState.FED_WINDOW);
        if (now.isBefore(offAt)) {
            return MealState.fed(Duration.between(now, offAt).toSeconds());
        }
        return MealState.fasting(Duration.between(lastMealAt, now).toMinutes());
    }
}
