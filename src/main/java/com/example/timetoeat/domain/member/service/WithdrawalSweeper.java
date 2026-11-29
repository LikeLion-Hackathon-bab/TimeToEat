package com.example.timetoeat.domain.member.service;

import com.example.timetoeat.domain.member.repository.MemberWithdrawalRepository;
import lombok.extern.slf4j.Slf4j;
import org.springframework.data.domain.PageRequest;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.transaction.event.TransactionPhase;
import org.springframework.transaction.event.TransactionalEventListener;
import org.springframework.transaction.support.TransactionTemplate;

import java.time.Clock;
import java.time.LocalDateTime;

/**
 * 탈퇴 뒤 정리(다른 회원과 얽힌 활동, 카카오 연결 끊기).
 * 탈퇴 커밋 바로 뒤에 한 번 돌고, 끝나지 않은 것은 10분마다 다시 돈다(최대 {@link #MAX_ATTEMPTS}번).
 * 서버가 정리 도중 꺼져도 다음 주기에 이어서 한다.
 */
@Slf4j
@Component
public class WithdrawalSweeper {
    static final int MAX_ATTEMPTS = 12;

    private final MemberWithdrawalRepository withdrawals;
    private final WithdrawalActivityCleanup activity;
    private final KakaoUnlinkClient kakao;
    private final TransactionTemplate tx;
    private final Clock clock;

    public WithdrawalSweeper(MemberWithdrawalRepository withdrawals, WithdrawalActivityCleanup activity, KakaoUnlinkClient kakao,
                             org.springframework.transaction.PlatformTransactionManager txManager, Clock clock) {
        this.withdrawals = withdrawals;
        this.activity = activity;
        this.kakao = kakao;
        // AFTER_COMMIT 에서 부르므로 새 트랜잭션이어야 기록이 실제로 커밋된다
        this.tx = new TransactionTemplate(txManager);
        this.tx.setPropagationBehavior(org.springframework.transaction.TransactionDefinition.PROPAGATION_REQUIRES_NEW);
        this.clock = clock;
    }

    @TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT)
    public void onWithdrawn(MemberWithdrawalService.Withdrawn event) {
        process(event.memberId());
    }

    @Scheduled(fixedDelayString = "${member.withdrawal-sweep-ms:600000}", initialDelayString = "${member.withdrawal-sweep-initial-ms:120000}")
    public void sweep() {
        var before = LocalDateTime.now(clock).minusMinutes(1); // 방금 탈퇴한 것은 커밋 뒤 처리가 맡는다
        for (Long memberId : withdrawals.findPending(before, MAX_ATTEMPTS, PageRequest.of(0, 50))) {
            process(memberId);
        }
    }

    /** 여러 번 불려도 결과가 같다. */
    public void process(Long memberId) {
        try {
            var w = tx.execute(st -> withdrawals.findById(memberId).orElse(null));
            if (w == null) return;
            boolean activityOk = w.getCleanupDoneAt() != null || activity.run(memberId);
            KakaoUnlinkClient.Result kakaoResult = w.getKakaoUserId() == null ? null : kakao.unlink(w.getKakaoUserId());
            tx.executeWithoutResult(s -> withdrawals.findById(memberId).ifPresent(row -> {
                var now = LocalDateTime.now(clock);
                row.cleanupTried();
                if (activityOk && row.getCleanupDoneAt() == null) row.cleanupDone(now);
                if (kakaoResult != null) {
                    switch (kakaoResult) {
                        case UNLINKED, ALREADY_GONE -> row.kakaoFinished(now);
                        // 어드민 키가 없으면 앞으로도 끊을 수 없으니 회원번호를 더 들고 있지 않는다
                        case SKIPPED -> row.kakaoFinished(null);
                        case FAILED -> {
                            if (row.getCleanupAttempts() >= MAX_ATTEMPTS) row.kakaoFinished(null);
                        }
                    }
                }
            }));
        } catch (RuntimeException e) {
            log.warn("탈퇴 정리 중 오류 member={} ({}), 다음 주기에 다시 시도", memberId, e.toString());
        }
    }
}
