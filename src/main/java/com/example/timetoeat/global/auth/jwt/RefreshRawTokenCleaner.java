package com.example.timetoeat.global.auth.jwt;

import com.example.timetoeat.domain.member.repository.RefreshTokenRepository;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/**
 * DB 에 남은 refresh 토큰 원문을 주기적으로 지운다(#653 2단계).
 * 겹치기 배포 중에는 1단계 서버가 잠깐 더 떠서 원문을 쓴다. 배포 때 도는 SQL 은 그보다 먼저 돌아 그 원문을 못 지운다.
 * 그래서 앱이 기본 10분 뒤부터 10분마다 지운다. 겹치기가 끝난 뒤 첫 차례에 원문이 0 이 되고, 그 뒤로는 빈 색인 구간만 본다.
 * 원문을 남기는 설정(jwt.refresh-keep-raw-token=true)이면 아무것도 하지 않는다.
 * 끄기: jwt.refresh-raw-cleanup.enabled=false. 원문 열을 없애는 3단계에서 이 클래스도 지운다.
 */
@Slf4j
@Component
@ConditionalOnProperty(prefix = "jwt.refresh-raw-cleanup", name = "enabled", havingValue = "true", matchIfMissing = true)
public class RefreshRawTokenCleaner {
    private final RefreshTokenRepository sessions;
    private final boolean keepRawToken;

    public RefreshRawTokenCleaner(RefreshTokenRepository sessions,
                                  @Value("${jwt.refresh-keep-raw-token:false}") boolean keepRawToken) {
        this.sessions = sessions;
        this.keepRawToken = keepRawToken;
    }

    @Scheduled(initialDelayString = "${jwt.refresh-raw-cleanup.initial-delay-ms:600000}",
            fixedDelayString = "${jwt.refresh-raw-cleanup.delay-ms:600000}")
    public void run() {
        try {
            clean();
        } catch (RuntimeException e) {
            log.warn("refresh raw token cleanup failed msg={}", e.getMessage());
        }
    }

    /** 지운 행 수(지금 토큰 + 앞 토큰). 시험은 이것을 직접 부른다. */
    public int clean() {
        if (keepRawToken) return 0;
        int n = sessions.clearRawTokens() + sessions.clearRawPreviousTokens();
        if (n > 0) log.info("refresh raw tokens cleared rows={}", n);
        return n;
    }
}
