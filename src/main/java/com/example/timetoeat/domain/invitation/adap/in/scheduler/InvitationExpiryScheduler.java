package com.example.timetoeat.domain.invitation.adap.in.scheduler;

import com.example.timetoeat.domain.invitation.application.service.InvitationExpirySweeper;
import lombok.RequiredArgsConstructor;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/**
 * 1분마다 마감 지난 초대를 만료로 바꾼다(InvitationExpirySweeper, #344). invitation.expiry.scheduler.enabled=false 로 끈다
 * (통합 시험은 끄고 sweep()을 직접 부른다).
 */
@Component
@RequiredArgsConstructor
@ConditionalOnProperty(prefix = "invitation.expiry.scheduler", name = "enabled", havingValue = "true", matchIfMissing = true)
public class InvitationExpiryScheduler {
    private final InvitationExpirySweeper sweeper;
    private final com.example.timetoeat.domain.invitation.group.GroupInvitationSweeper groupSweeper;

    @Scheduled(fixedDelayString = "${invitation.expiry.scheduler.fixed-delay-ms:60000}",
               initialDelayString = "${invitation.expiry.scheduler.initial-delay-ms:30000}")
    public void run() {
        // 그룹 먼저: 마감 그룹을 확정하면서 그 안의 대기 초대도 EXPIRED 로 바꾼다(#399). 실패해도 1:1 정리는 한다.
        try {
            groupSweeper.sweep();
        } catch (RuntimeException e) {
            org.slf4j.LoggerFactory.getLogger(InvitationExpiryScheduler.class).warn("그룹 초대 마감 정리 실패: {}", e.getMessage());
        }
        sweeper.sweep();
    }
}
