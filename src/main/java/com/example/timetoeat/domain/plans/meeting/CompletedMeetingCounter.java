package com.example.timetoeat.domain.plans.meeting;

import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;

/** 마이페이지 통계(#357)용: 기간 안에 이미 만난 확정 약속 수(공고 + 초대 + 그룹 초대). meetingAt 은 Asia/Seoul 벽시계. */
@Component
@RequiredArgsConstructor
public class CompletedMeetingCounter {
    private final MeetingRepository meetings;
    private final ConfirmedInvitationRepository invitationResults;
    private final com.example.timetoeat.domain.invitation.group.GroupInvitationStore groups;

    /** [from, until) 사이의 약속. until 은 호출자가 '지금'과 기간 끝 중 이른 쪽으로 준다. */
    @Transactional(readOnly = true)
    public long count(long viewer, LocalDateTime from, LocalDateTime until) {
        if (!from.isBefore(until)) return 0;
        return meetings.countVisibleBetween(viewer, from, until)
                + invitationResults.countVisibleBetween(viewer, from, until)
                + groups.countVisibleBetween(viewer, from, until); // 그룹 초대 밥약(#441). 세 종류 모두 취소된 약속은 뺀다
    }
}
