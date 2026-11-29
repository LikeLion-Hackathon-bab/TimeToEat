package com.example.timetoeat.global.auth.service;

import com.example.timetoeat.domain.member.entity.MemberEntity;
import com.example.timetoeat.domain.member.repository.MemberJpaRepository;
import com.example.timetoeat.domain.member.repository.RefreshTokenRepository;
import com.example.timetoeat.domain.push.repository.PushTokenRepository;
import com.example.timetoeat.global.auth.demo.DemoAccounts;
import com.example.timetoeat.global.auth.jwt.RefreshRotationGrace;
import com.example.timetoeat.global.auth.jwt.SessionVersionGuard;
import com.example.timetoeat.global.error.GlobalErrorCode;
import com.example.timetoeat.global.error.exception.CustomException;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

/**
 * 모든 기기에서 로그아웃한다. 휴대폰을 잃어버렸거나 남의 기기에 로그인을 두고 왔을 때 쓴다.
 * - 세션 번호를 올려 이미 나간 access 토큰을 모두 막는다
 * - refresh 행을 모두 지워 어느 기기도 갱신하지 못하게 한다
 * - 푸시 토큰을 모두 지워 로그아웃된 기기로 알림이 가지 않게 한다
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class LogoutAllService {
    private final MemberJpaRepository memberRepo;
    private final RefreshTokenRepository refreshTokenRepository;
    private final PushTokenRepository pushTokenRepository;
    private final RefreshRotationGrace rotationGrace;
    private final SessionVersionGuard sessionVersionGuard;

    @Transactional
    public void logoutAll(Long memberId) {
        // 로그인(JwtService.issueForMember)과 같은 회원 행 잠금으로 줄을 세운다.
        // 겹친 로그인은 이 처리 전에 끝나 아래에서 지워지거나, 이 처리 뒤에 새 번호로 토큰을 받는다.
        MemberEntity member = memberRepo.findByIdForUpdate(memberId)
                .orElseThrow(() -> new CustomException(GlobalErrorCode.INVALID_TOKEN));
        // 시연 계정은 여러 사람이 같이 쓴다. 한 사람이 다른 사람을 모두 내보내지 못하게 막는다.
        if (DemoAccounts.isDemoEmail(member.getEmail())) {
            throw new CustomException(GlobalErrorCode.DEMO_LOGOUT_ALL_NOT_ALLOWED);
        }

        memberRepo.increaseSessionVersion(memberId);
        refreshTokenRepository.deleteAllByMemberId(memberId);
        int pushTokens = pushTokenRepository.deleteAllByMemberId(memberId);
        rotationGrace.forget(memberId);
        log.info("logout-all memberId={} pushTokens={}", memberId, pushTokens);

        // 커밋 전에 캐시를 비우면 그 사이 요청이 옛 번호를 다시 담을 수 있다
        if (TransactionSynchronizationManager.isSynchronizationActive()) {
            TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
                @Override
                public void afterCommit() {
                    sessionVersionGuard.evict(memberId);
                }
            });
        } else {
            sessionVersionGuard.evict(memberId);
        }
    }
}
