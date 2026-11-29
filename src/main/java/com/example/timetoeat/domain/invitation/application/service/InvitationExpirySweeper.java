package com.example.timetoeat.domain.invitation.application.service;

import com.example.timetoeat.domain.invitation.adap.out.persistence.InvitationRepository;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

import java.time.Clock;
import java.time.LocalDateTime;

/**
 * 응답 마감이 지난 대기 중 초대를 EXPIRED 로 바꾼다(#344).
 * 수락·거절·취소·목록은 마감 시각을 직접 보므로 이 정리가 늦어도 결과는 같다. 정리는 저장된 상태를 맞추는 일이다.
 * UPDATE 한 번이고 이벤트를 내지 않아, 인스턴스가 여럿이거나 겹쳐 돌아도 결과가 같다(잠금 불필요).
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class InvitationExpirySweeper {
    private final InvitationRepository invitations;
    private final Clock clock;

    /** @return 이번에 만료로 바꾼 초대 수 */
    @Transactional
    public int sweep() {
        int n = invitations.expireDue(LocalDateTime.now(clock));
        if (n > 0) log.info("응답 마감이 지난 초대 {}건을 만료로 바꿨습니다.", n);
        return n;
    }
}
