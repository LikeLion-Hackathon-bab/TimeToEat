package com.example.timetoeat.global.auth.demo;

import com.example.timetoeat.domain.member.repository.MemberJpaRepository;
import com.example.timetoeat.domain.member.repository.RefreshTokenRepository;
import com.example.timetoeat.global.auth.jwt.SessionVersionGuard;
import com.example.timetoeat.global.event.AfterCommit;
import com.example.timetoeat.global.event.AfterCommit.NoTransaction;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

import java.util.ArrayList;
import java.util.List;

/**
 * 시연이 꺼졌거나 기한이 지난 상태로 기동하면 시연 회원의 refresh 토큰을 지운다(리뷰 D1).
 * 세션 번호(session_version)도 올려 이미 받은 access 토큰을 바로 끊는다. 전에는 refresh 만 지워서
 * 시연 코드를 나눠 받은 사람이 access 토큰 만료(최대 60분)까지 Spring·Socket 을 계속 쓸 수 있었다(RX-5).
 * 모든 기기 로그아웃(LogoutAllService)과 같은 방식이다. 시연 회원 5명뿐이라 기동마다 올려도 부담이 없다.
 * 재기동 없이 기한이 지나는 경우는 JwtService.reissue 가 막는다.
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class DemoTokenRevoker implements ApplicationRunner {
    private final DemoLoginWindow window;
    private final MemberJpaRepository members;
    private final RefreshTokenRepository refreshTokens;
    private final SessionVersionGuard sessionVersionGuard;

    @Override
    @Transactional
    public void run(ApplicationArguments args) {
        if (window.isOpen()) return;
        int revoked = 0;
        List<Long> closed = new ArrayList<>();
        for (int n = 1; n <= DemoLoginProperties.ACCOUNT_COUNT; n++) {
            var member = members.findByEmail(DemoAccounts.email(n)).orElse(null);
            if (member == null) continue;
            // refresh 가 없어도 올린다. 한 기기 로그아웃 뒤에도 그 기기의 access 토큰은 만료까지 남아 있다
            members.increaseSessionVersion(member.getId());
            closed.add(member.getId());
            if (refreshTokens.existsByMemberId(member.getId())) {
                refreshTokens.deleteAllByMemberId(member.getId());
                revoked++;
            }
        }
        if (closed.isEmpty()) return;
        // 커밋 전에 캐시를 비우면 그 사이 요청이 옛 번호를 다시 담을 수 있다
        AfterCommit.run(NoTransaction.RUN_NOW, () -> closed.forEach(sessionVersionGuard::evict));
        if (revoked > 0) log.warn("시연이 닫혀 있어 시연 회원 refresh 토큰 {}개를 지웠습니다.", revoked);
        log.info("시연이 닫혀 있어 시연 회원 {}명의 세션 번호를 올렸습니다(남은 access 토큰 끊기).", closed.size());
    }
}
