// src/main/java/com/example/timetoeat/domain/member/service/MemberSummaryQueryService.java
package com.example.timetoeat.domain.member.service;

import com.example.timetoeat.domain.member.dto.response.MemberSummaryResponse;
import com.example.timetoeat.domain.friend.service.FriendDirectory;
import com.example.timetoeat.domain.plans.meeting.MeetingService;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;


@Service
@RequiredArgsConstructor
@Transactional(readOnly = true)
public class MemberSummaryQueryService {

    private final FriendDirectory friendDirectory;
    private final MeetingService meetingService;

    /** 내 친구 수·완료 밥약 수·예정 밥약 수. 친구 목록, 밥약 목록과 같은 출처에서 센다(이전에는 임의 숫자였다). */
    public MemberSummaryResponse getMySummary(Long memberId) {
        int friends = friendDirectory.friendsOf(memberId).size();
        MeetingService.Counts meetings = meetingService.counts(memberId);
        return MemberSummaryResponse.of(friends, meetings.done(), meetings.planned());
    }
}
