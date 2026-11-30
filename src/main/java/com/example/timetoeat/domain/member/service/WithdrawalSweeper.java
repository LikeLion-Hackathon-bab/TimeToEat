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
import java.time.Duration;
import java.time.LocalDateTime;

/**
 * 탈퇴 뒤 정리(다른 회원과 얽힌 활동, 카카오 연결 끊기).
 *
 * - 탈퇴 커밋 바로 뒤: 상태 캐시를 비우고 활동을 한 번 정리한다.
 * - {@link #SETTLE} 이 지난 뒤(10분 주기): 개인정보 삭제·익명화·활동 정리를 한 번 더 한다. 탈퇴 직전에 토큰 검사를
 *   통과해 회원 행 잠금을 기다리던 요청(글·좋아요·참여)이 탈퇴 커밋 뒤에 저장될 수 있어서다. 이 재실행이 성공해야
 *   정리 완료로 적는다. 모든 단계는 여러 번 해도 같다. 활동 정리는 최대 {@link #MAX_ATTEMPTS}번.
 * - 사진 원본: 정리가 끝나고 {@link #PHOTO_DELAY} 가 지나면 Socket 에 S3 삭제를 맡긴다(처리방침: 30일 안, #457).
 *   탈퇴 전에 받은 업로드 주소·토큰으로 늦게 올라온 파일까지 지우려고 기다린다. 최대 {@link #PHOTO_MAX_ATTEMPTS}번(10분 주기로 약 7일).
 * - 카카오 연결 끊기: 활동 정리와 따로, 어드민 키가 있을 때만 주기마다 시도한다(최대 {@link #MAX_ATTEMPTS}번). 키가 없거나
 *   틀리면 회원번호를 들고 기다리고, 키를 고치면 다음 주기에 끊고 지운다. 같은 카카오 계정으로 이미 다시 가입했으면 끊지 않고 번호만 지운다. 탈퇴 응답을 늦추지 않게 커밋 직후에는 부르지 않는다.
 */
@Slf4j
@Component
public class WithdrawalSweeper {
    static final int MAX_ATTEMPTS = 12;
    static final Duration SETTLE = Duration.ofMinutes(1);
    private static final int BATCH = 20;
    static final Duration PHOTO_DELAY = Duration.ofHours(2);
    static final int PHOTO_MAX_ATTEMPTS = 1000;

    private final MemberWithdrawalRepository withdrawals;
    private final WithdrawalActivityCleanup activity;
    private final WithdrawalDataEraser eraser;
    private final MemberStatusGuard statusGuard;
    private final KakaoUnlinkClient kakao;
    private final WithdrawnPhotoClient photos;
    private final TransactionTemplate tx;
    private final Clock clock;
    @jakarta.persistence.PersistenceContext
    private jakarta.persistence.EntityManager em;

    public WithdrawalSweeper(MemberWithdrawalRepository withdrawals, WithdrawalActivityCleanup activity,
                             WithdrawalDataEraser eraser, MemberStatusGuard statusGuard, KakaoUnlinkClient kakao,
                             WithdrawnPhotoClient photos,
                             org.springframework.transaction.PlatformTransactionManager txManager, Clock clock) {
        this.withdrawals = withdrawals;
        this.activity = activity;
        this.eraser = eraser;
        this.statusGuard = statusGuard;
        this.kakao = kakao;
        this.photos = photos;
        // AFTER_COMMIT 에서 부르므로 새 트랜잭션이어야 기록이 실제로 커밋된다
        this.tx = new TransactionTemplate(txManager);
        this.tx.setPropagationBehavior(org.springframework.transaction.TransactionDefinition.PROPAGATION_REQUIRES_NEW);
        this.clock = clock;
    }

    @TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT)
    public void onWithdrawn(MemberWithdrawalService.Withdrawn event) {
        // 커밋 전에 비우면 그 사이 요청이 커밋 전 ACTIVE 를 다시 캐시할 수 있다
        statusGuard.evict(event.memberId());
        process(event.memberId());
    }

    @Scheduled(fixedDelayString = "${member.withdrawal-sweep-ms:600000}", initialDelayString = "${member.withdrawal-sweep-initial-ms:120000}")
    public void sweep() {
        var before = LocalDateTime.now(clock).minus(SETTLE);
        for (Long memberId : withdrawals.findPending(before, MAX_ATTEMPTS, PageRequest.of(0, BATCH))) {
            process(memberId);
        }
        var photoBefore = LocalDateTime.now(clock).minus(PHOTO_DELAY);
        for (Long memberId : withdrawals.findPhotosPending(photoBefore, PHOTO_MAX_ATTEMPTS, PageRequest.of(0, BATCH))) {
            deletePhotos(memberId);
        }
        if (!kakao.configured()) return;
        for (Long memberId : withdrawals.findKakaoPending(MAX_ATTEMPTS, PageRequest.of(0, BATCH))) {
            unlinkKakao(memberId);
        }
    }

    /** 활동 정리. 여러 번 불려도 결과가 같다. */
    public void process(Long memberId) {
        try {
            var w = tx.execute(st -> withdrawals.findById(memberId).orElse(null));
            if (w == null || w.getCleanupDoneAt() != null) return;
            boolean settled = !w.getWithdrawnAt().isAfter(LocalDateTime.now(clock).minus(SETTLE));
            boolean ok = true;
            if (settled) ok = eraseAgain(memberId);
            ok &= activity.run(memberId);
            boolean done = ok && settled;
            tx.executeWithoutResult(s -> withdrawals.findById(memberId).ifPresent(row -> {
                row.cleanupTried();
                if (done) row.cleanupDone(LocalDateTime.now(clock));
                else if (row.getCleanupAttempts() >= MAX_ATTEMPTS)
                    log.error("탈퇴 정리 {}번 실패, 더 시도하지 않음 member={}. 수동 확인 필요", MAX_ATTEMPTS, memberId);
            }));
        } catch (RuntimeException e) {
            log.warn("탈퇴 정리 중 오류 member={} ({}), 다음 주기에 다시 시도", memberId, e.toString());
        }
    }

    /** 사진 원본 삭제. 여러 번 불려도 결과가 같다. */
    public void deletePhotos(Long memberId) {
        try {
            boolean ok = photos.deleteUploads(memberId);
            tx.executeWithoutResult(s -> withdrawals.findById(memberId).ifPresent(row -> {
                row.photosTried();
                if (ok) row.photosDeleted(LocalDateTime.now(clock));
                else if (row.getPhotosAttempts() >= PHOTO_MAX_ATTEMPTS)
                    log.error("탈퇴 회원 사진 원본 삭제 {}번 실패, 더 시도하지 않음 member={}. 수동 확인 필요", PHOTO_MAX_ATTEMPTS, memberId);
            }));
        } catch (RuntimeException e) {
            log.warn("탈퇴 회원 사진 원본 삭제 기록 실패 member={} ({})", memberId, e.toString());
        }
    }

    private boolean eraseAgain(Long memberId) {
        try {
            tx.executeWithoutResult(s -> {
                eraser.erase(memberId);
                eraser.reapplyAnonymization(memberId);
            });
            statusGuard.evict(memberId);
            return true;
        } catch (RuntimeException e) {
            log.warn("탈퇴 개인정보 재삭제 실패 member={} ({})", memberId, e.toString());
            return false;
        }
    }

    private boolean rejoined(String kakaoUserId) {
        return Boolean.TRUE.equals(tx.execute(st -> ((Number) em.createNativeQuery(
                "SELECT COUNT(*) FROM social_account WHERE registration_id = 'kakao' AND provider_id = :k")
                .setParameter("k", kakaoUserId).getSingleResult()).longValue() > 0));
    }

    public void unlinkKakao(Long memberId) {
        try {
            var w = tx.execute(st -> withdrawals.findById(memberId).orElse(null));
            if (w == null || w.getKakaoUserId() == null) return;
            if (rejoined(w.getKakaoUserId())) {
                // 같은 카카오 계정으로 이미 다시 가입했다. 끊으면 새 계정의 연결이 끊기므로 번호만 지운다.
                tx.executeWithoutResult(s -> withdrawals.findById(memberId).ifPresent(row -> row.kakaoFinished(null)));
                return;
            }
            var result = kakao.unlink(w.getKakaoUserId());
            // 키가 없거나 틀림: 시도로 세지 않고 키를 고칠 때까지 기다린다
            if (result == KakaoUnlinkClient.Result.SKIPPED || result == KakaoUnlinkClient.Result.BAD_KEY) return;
            tx.executeWithoutResult(s -> withdrawals.findById(memberId).ifPresent(row -> {
                row.kakaoTried();
                switch (result) {
                    case UNLINKED, ALREADY_GONE -> row.kakaoFinished(LocalDateTime.now(clock));
                    default -> {
                        if (row.getKakaoAttempts() >= MAX_ATTEMPTS) {
                            log.error("카카오 연결 끊기 {}번 실패, 회원번호를 지우고 그만둠 member={}", MAX_ATTEMPTS, memberId);
                            row.kakaoFinished(null);
                        }
                    }
                }
            }));
        } catch (RuntimeException e) {
            log.warn("카카오 연결 끊기 중 오류 member={} ({})", memberId, e.toString());
        }
    }
}
