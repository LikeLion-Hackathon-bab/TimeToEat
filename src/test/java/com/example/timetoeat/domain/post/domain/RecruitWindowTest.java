package com.example.timetoeat.domain.post.domain;

import com.example.timetoeat.domain.post.domain.vo.member.MemberId;
import com.example.timetoeat.domain.post.domain.vo.post.PostId;
import org.junit.jupiter.api.Test;

import java.time.LocalDateTime;

import static org.assertj.core.api.Assertions.assertThat;

/** N-B2: 모집은 2시간까지, 만나기 30분 전에 끝난다. 만날 시간은 40분 뒤~내일. */
class RecruitWindowTest {
    private static final LocalDateTime NOW = LocalDateTime.of(2026, 12, 5, 11, 0);

    @Test
    void deadlineIsTwoHoursWhenMeetingIsFar() {
        assertThat(RecruitWindow.deadline(NOW, NOW.plusHours(5))).isEqualTo(NOW.plusHours(2));
    }

    @Test
    void deadlineIsThirtyMinutesBeforeMeetingWhenMeetingIsNear() {
        assertThat(RecruitWindow.deadline(NOW, NOW.plusMinutes(90))).isEqualTo(NOW.plusMinutes(60));
        assertThat(RecruitWindow.deadline(NOW, NOW.plusMinutes(150))).isEqualTo(NOW.plusHours(2));
    }

    @Test
    void meetingMustBeAtLeastFortyMinutesAway() {
        assertThat(RecruitWindow.tooSoon(NOW, NOW.plusMinutes(39))).isTrue();
        assertThat(RecruitWindow.tooSoon(NOW, NOW.plusMinutes(40))).isFalse();
    }

    @Test
    void meetingCanBeUntilEndOfTomorrow() {
        assertThat(RecruitWindow.tooFar(NOW, LocalDateTime.of(2026, 12, 6, 23, 55))).isFalse();
        assertThat(RecruitWindow.tooFar(NOW, LocalDateTime.of(2026, 12, 7, 0, 0))).isTrue();
    }

    @Test
    void reopenNeedsTenMinutesOfRecruiting() {
        assertThat(RecruitWindow.canReopen(NOW, NOW.plusMinutes(40))).isTrue();
        assertThat(RecruitWindow.canReopen(NOW, NOW.plusMinutes(39))).isFalse();
    }

    @Test
    void editMovingMeetingEarlierPullsDeadlineToThirtyMinutesBefore() {
        Post post = Post.withId(PostId.of(1L), new MemberId(1L), 3, Status.OPEN, NOW, NOW.plusHours(2),
                NOW.plusHours(5), "정문", "점심", null);
        Post edited = post.edit("점심", NOW.plusMinutes(60), "정문", 3);
        assertThat(edited.getExpiredAt()).isEqualTo(NOW.plusMinutes(30));
        // 늦추면 마감은 그대로
        assertThat(post.edit("점심", NOW.plusHours(8), "정문", 3).getExpiredAt()).isEqualTo(NOW.plusHours(2));
    }

    @Test
    void editKeepingMeetingTimeKeepsDeadline() {
        // 예전 규칙(만날 시간까지 모집)으로 올린 공고: 만나기 20분 전인데 마감은 만날 시간
        Post legacy = Post.withId(PostId.of(1L), new MemberId(1L), 3, Status.OPEN, NOW.minusMinutes(100), NOW.plusMinutes(20),
                NOW.plusMinutes(20), "정문", "점심", null);
        assertThat(legacy.edit("저녁", NOW.plusMinutes(20), "정문", 3).getExpiredAt()).isEqualTo(NOW.plusMinutes(20));
    }
}
