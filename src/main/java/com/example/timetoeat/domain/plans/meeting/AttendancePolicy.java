package com.example.timetoeat.domain.plans.meeting;

import java.time.Duration;
import java.time.LocalDateTime;
import java.util.Collection;
import java.util.Map;

/**
 * 참석 확인 규칙(#345). 목록·상세와 확인 API가 같은 판정을 쓰게 한 곳에 둔다.
 *
 * 기간: 약속 시각부터 24시간. 그 전에는 아직 만나지 않았고, 그 뒤에는 기억이 흐려져 기록을 믿기 어렵다.
 * 완료: 참석을 확인한 사람이 두 명 이상(함께 먹은 식사). 확인하지 않은 사람은 노쇼로 치지 않고 그냥 '확인 안 함'이다.
 */
final class AttendancePolicy {
    private AttendancePolicy() {}

    static final Duration WINDOW = Duration.ofHours(24);
    static final int MIN_ATTENDED = 2;

    /** 약속 완료 상태. 저장하지 않고 약속 시각·취소 여부·참석 기록으로 매번 계산한다. */
    enum Completion { UPCOMING, COMPLETION_PENDING, COMPLETED, NOT_COMPLETED, CANCELLED }

    static LocalDateTime deadline(LocalDateTime meetingAt) { return meetingAt.plus(WINDOW); }

    /** 지금 참석을 남길 수 있는지: 취소되지 않았고, 약속 시각 이후, 마감 전(마감 시각 포함). */
    static boolean windowOpen(boolean cancelled, LocalDateTime meetingAt, LocalDateTime now) {
        return !cancelled && !now.isBefore(meetingAt) && !now.isAfter(deadline(meetingAt));
    }

    /** members: 지금 약속에 있는 사람. 빠진 사람의 기록이 남아 있어도 세지 않는다. */
    static int attendedCount(Map<Long, Boolean> records, Collection<Long> members) {
        int n = 0;
        for (Long m : members) if (Boolean.TRUE.equals(records.get(m))) n++;
        return n;
    }

    static Completion completion(boolean cancelled, LocalDateTime meetingAt, LocalDateTime now, int attended) {
        if (cancelled) return Completion.CANCELLED;
        if (now.isBefore(meetingAt)) return Completion.UPCOMING;
        if (attended >= MIN_ATTENDED) return Completion.COMPLETED;
        if (!now.isAfter(deadline(meetingAt))) return Completion.COMPLETION_PENDING;
        return Completion.NOT_COMPLETED;
    }
}
