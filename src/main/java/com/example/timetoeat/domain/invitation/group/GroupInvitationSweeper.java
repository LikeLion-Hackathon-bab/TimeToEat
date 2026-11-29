package com.example.timetoeat.domain.invitation.group;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

/**
 * 응답 마감이 지난 그룹 초대를 정리한다(#399). 수락한 사람이 있으면 확정, 없으면 종료.
 * 그룹마다 따로 트랜잭션을 연다. 한 그룹이 실패해도 다른 그룹은 진행하고, 실패한 그룹은 다음 회차에 다시 본다.
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class GroupInvitationSweeper {
    static final int BATCH = 100;
    private final GroupInvitationService groups;

    /** 정리한 그룹 수. */
    public int sweep() {
        int done = 0;
        for (Long id : groups.dueGroups(BATCH)) {
            try {
                if (groups.finishIfDue(id)) done++;
            } catch (RuntimeException e) {
                log.warn("그룹 초대 {} 마감 정리 실패(다음 회차에 다시): {}", id, e.getMessage());
            }
        }
        return done;
    }
}
