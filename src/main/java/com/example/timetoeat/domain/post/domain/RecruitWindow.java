package com.example.timetoeat.domain.post.domain;

import java.time.Duration;
import java.time.LocalDateTime;

/**
 * 공고 모집 기간 규칙(N-B2).
 *
 * 모집은 올린 뒤 2시간까지 받되, 만나기 30분 전에는 끝낸다. 마감 뒤 대기실에서 메뉴·식당을 정하고 이동할 시간이 필요하다.
 * 그래서 만날 시간은 지금부터 40분 뒤(모집 10분 + 마감 30분)부터 고를 수 있고, 내일까지만 고를 수 있다.
 * 시각은 모두 한국 벽시계(LocalDateTime)다.
 */
public final class RecruitWindow {
    /** 새 공고·다시 모집한 공고의 최대 모집 기간. */
    public static final Duration MAX_RECRUIT = Duration.ofHours(2);
    /** 만날 시간보다 이만큼 먼저 모집을 끝낸다. */
    public static final Duration CLOSE_BEFORE_MEETING = Duration.ofMinutes(30);
    /** 모집을 이보다 짧게는 열지 않는다. */
    public static final Duration MIN_RECRUIT = Duration.ofMinutes(10);

    public static final String TOO_SOON = "만날 시간은 지금부터 40분 뒤부터 고를 수 있어요. 모집은 만나기 30분 전에 끝나요.";
    public static final String TOO_FAR = "만날 시간은 내일까지 고를 수 있어요.";

    private RecruitWindow() {}

    /** 모집 마감 시각: min(지금+2시간, 만날 시간-30분). */
    public static LocalDateTime deadline(LocalDateTime now, LocalDateTime meetingAt) {
        LocalDateTime byMeeting = meetingAt.minus(CLOSE_BEFORE_MEETING);
        LocalDateTime byWindow = now.plus(MAX_RECRUIT);
        return byWindow.isBefore(byMeeting) ? byWindow : byMeeting;
    }

    /** 고를 수 있는 가장 이른 만날 시간(지금+40분). */
    public static LocalDateTime earliestMeetingAt(LocalDateTime now) {
        return now.plus(MIN_RECRUIT).plus(CLOSE_BEFORE_MEETING);
    }

    /** 만날 시간이 너무 가까워 모집할 시간이 모자라면 true. */
    public static boolean tooSoon(LocalDateTime now, LocalDateTime meetingAt) {
        return meetingAt.isBefore(earliestMeetingAt(now));
    }

    /** 내일보다 뒤(모레 0시 이후)면 true. */
    public static boolean tooFar(LocalDateTime now, LocalDateTime meetingAt) {
        return !meetingAt.isBefore(now.toLocalDate().plusDays(2).atStartOfDay());
    }

    /** 다시 모집할 수 있을 만큼 마감까지 시간이 남았는지(마감 뒤 자리가 빈 공고, RoomLeaveService). */
    public static boolean canReopen(LocalDateTime now, LocalDateTime meetingAt) {
        return !deadline(now, meetingAt).isBefore(now.plus(MIN_RECRUIT));
    }
}
