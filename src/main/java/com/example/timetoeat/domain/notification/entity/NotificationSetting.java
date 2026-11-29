package com.example.timetoeat.domain.notification.entity;

import com.example.timetoeat.global.util.BaseTimeEntity;
import jakarta.persistence.*;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;
import org.hibernate.annotations.DynamicUpdate;

import java.time.LocalTime;

/**
 * 회원 한 명의 알림 설정. 행이 없으면 기본값({@link #defaults})으로 본다.
 * 설정은 푸시에만 쓴다. 알림함에는 설정과 상관없이 알림이 쌓인다.
 * 광고성 알림 수신 동의는 여기 두지 않는다. 약관 동의 표(member_agreement)의 MARKETING 을 쓴다({@link com.example.timetoeat.domain.notification.service.MarketingConsentLookup}).
 * DynamicUpdate: 두 기기에서 서로 다른 항목을 동시에 바꿔도 바꾼 열만 써서 서로 덮지 않게 한다.
 */
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
@Entity
@DynamicUpdate
@Table(name = "notification_setting")
public class NotificationSetting extends BaseTimeEntity {

    public static final LocalTime DEFAULT_QUIET_START = LocalTime.of(22, 0);
    public static final LocalTime DEFAULT_QUIET_END = LocalTime.of(8, 0);

    @Id
    @Column(name = "member_id")
    private Long memberId;

    @Column(name = "push_enabled", nullable = false)
    private boolean pushEnabled = true;

    @Column(name = "activity_enabled", nullable = false)
    private boolean activityEnabled = true;

    @Column(name = "meal_enabled", nullable = false)
    private boolean mealEnabled = true;

    @Column(name = "benefit_enabled", nullable = false)
    private boolean benefitEnabled = true;

    @Column(name = "news_enabled", nullable = false)
    private boolean newsEnabled = true;

    @Column(name = "quiet_enabled", nullable = false)
    private boolean quietEnabled = false;

    @Column(name = "quiet_start", nullable = false)
    private LocalTime quietStart = DEFAULT_QUIET_START;

    @Column(name = "quiet_end", nullable = false)
    private LocalTime quietEnd = DEFAULT_QUIET_END;

    private NotificationSetting(Long memberId) {
        this.memberId = memberId;
    }

    /** 저장하지 않은 기본 설정. */
    public static NotificationSetting defaults(Long memberId) {
        return new NotificationSetting(memberId);
    }

    public boolean groupEnabled(NotificationGroup group) {
        return switch (group) {
            case ACTIVITY -> activityEnabled;
            case MEAL -> mealEnabled;
            case BENEFIT -> benefitEnabled;
            case NEWS -> newsEnabled;
        };
    }

    public void changePush(boolean on) { this.pushEnabled = on; }
    public void changeActivity(boolean on) { this.activityEnabled = on; }
    public void changeMeal(boolean on) { this.mealEnabled = on; }
    public void changeBenefit(boolean on) { this.benefitEnabled = on; }
    public void changeNews(boolean on) { this.newsEnabled = on; }
    public void changeQuietEnabled(boolean on) { this.quietEnabled = on; }

    public void changeQuietHours(LocalTime start, LocalTime end) {
        if (start != null) this.quietStart = start;
        if (end != null) this.quietEnd = end;
    }
}
