package com.example.timetoeat.domain.referral.service;

import com.example.timetoeat.domain.article.event.ArticleCreatedEvent;
import com.example.timetoeat.domain.article.event.MealVerifiedEvent;
import com.example.timetoeat.domain.referral.entity.ReferralRewardStatus;
import com.example.timetoeat.domain.referral.repository.ReferralCodeRepository;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;
import org.springframework.transaction.event.TransactionPhase;
import org.springframework.transaction.event.TransactionalEventListener;

/**
 * 글 작성·식사 확인이 커밋된 뒤 글쓴이가 추천으로 가입한 사람이면 추천 보상을 진행한다(#354).
 * 글 작성과 따로 처리해서, 보상이 실패해도 글은 남는다. 실패한 건은 {@link ReferralRewardSweeper} 가 다시 본다.
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class ReferralRewardListener {

    private final ReferralCodeRepository referrals;
    private final ReferralRewardService rewards;

    @TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT, fallbackExecution = true)
    public void on(ArticleCreatedEvent e) {
        processFor(e.getAuthorId());
    }

    // 식사로 확인된 글만 보상한다. 사진 인식은 글 작성 뒤에 끝나므로 확인됐을 때 다시 본다(E-04).
    @TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT, fallbackExecution = true)
    public void on(MealVerifiedEvent e) {
        processFor(e.authorId());
    }

    private void processFor(Long authorId) {
        try {
            referrals.findByUsedBy_Id(authorId)
                    .filter(r -> r.getRewardStatus() == ReferralRewardStatus.PENDING
                            || r.getRewardStatus() == ReferralRewardStatus.QUALIFIED)
                    .ifPresent(r -> rewards.process(r.getId()));
        } catch (RuntimeException ex) {
            log.warn("referral reward after article failed authorId={} msg={}", authorId, ex.getMessage());
        }
    }
}
