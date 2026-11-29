package com.example.timetoeat.domain.meal.listener;

import com.example.timetoeat.domain.article.event.ArticleCreatedEvent;
import com.example.timetoeat.domain.article.repository.ArticleTagRepository;
import com.example.timetoeat.domain.meal.service.MealStatusRowCreator;
import com.example.timetoeat.domain.meal.service.MealStatusService;
import com.example.timetoeat.domain.meal.service.ShortLockWait;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.event.TransactionalEventListener;
import org.springframework.transaction.event.TransactionPhase;

import java.time.Duration;
import java.util.TreeSet;

@Slf4j
@Component
@RequiredArgsConstructor
public class MealStatusOnArticleCreatedListener {

    static final int MAX_ATTEMPTS = 3;
    /**
     * 리스너 전체 시간 상한. 요청 스레드에서 돌아 글 작성 응답이 그만큼 늦어진다.
     * 정상은 수 ms, 한 명이 잡혀 있으면 약 10초(한 번에 5초 + 그 회원 5초)라 그보다 넉넉히 둔다.
     * 회원 하나를 시작하기 전에만 확인하므로 가장 늦어도 상한 + 잠금 대기 두 번(약 30초)에 끝난다.
     * 상한을 넘으면 남은 회원은 건너뛰고 로그만 남긴다. 식사 상태는 다음 글이나 토글로 다시 맞춰진다.
     */
    static final Duration BUDGET = Duration.ofSeconds(20);
    Duration budget = BUDGET; // 시험에서만 줄인다

    private final MealStatusService mealStatusService;
    private final MealStatusRowCreator rowCreator;
    private final ArticleTagRepository tagRepository;

    // ArticleCommandService#createArticle() 에서 발행되는 이벤트를 AFTER_COMMIT에 처리
    // AFTER_COMMIT 시점의 REQUIRED 호출은 이미 커밋된 트랜잭션에 참여해 쓰기가 사라진다(F81).
    // NOT_SUPPORTED로 그 자원을 떼어 두고, 아래 서비스 호출이 각자 트랜잭션을 열어 커밋한다.
    @TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT)
    @Transactional(propagation = Propagation.NOT_SUPPORTED)
    public void handle(ArticleCreatedEvent e) {
        // 글쓴이와 태그된 멤버 모두 ON. 회원 id 오름차순으로 처리한다.
        // 글쓴이→태그 순이면, 서로를 태그한 두 친구가 동시에 올릴 때 서로의 행을 기다리며 교착이 났다(#217).
        var memberIds = new TreeSet<Long>(tagRepository.findTaggedMemberIdsByArticleId(e.getArticleId()));
        memberIds.add(e.getAuthorId());

        // 1) 없는 행은 회원마다 따로 커밋해 먼저 만든다. 한 트랜잭션에서 여러 새 행을 만들면 id 순이어도 교착이 났다(#221).
        long deadline = System.nanoTime() + budget.toNanos();
        for (Long id : memberIds) {
            if (System.nanoTime() > deadline) break; // 남은 회원은 아래 2)에서 행을 같이 만든다
            try {
                rowCreator.ensureRow(id);
            } catch (RuntimeException ex) {
                // 한 명이 실패해도 다른 회원은 계속한다. 행이 없으면 2)의 getOrCreate 가 다시 만든다.
                log.warn("meal status row not created. articleId={}, memberId={}", e.getArticleId(), id, ex);
            }
        }

        // 2) 한 트랜잭션에서 id 순 잠금 읽기 + UPDATE. 교착이면 몇 번 다시 한다.
        for (int attempt = 1; ; attempt++) {
            try {
                mealStatusService.markAteAll(memberIds, e.getMealAtKst());
                return;
            } catch (RuntimeException ex) {
                // 교착(1213)만 다시 한다. MySQL이 바로 감지해 지연이 거의 없다.
                // 잠금 대기 시간 초과(1205)는 누가 오래 잡고 있다는 뜻이라 다시 해도 또 기다리기만 한다.
                if (attempt < MAX_ATTEMPTS && ShortLockWait.isDeadlock(ex)) {
                    log.warn("meal status lock failed, retry {}/{}. articleId={}", attempt, MAX_ATTEMPTS, e.getArticleId());
                    try { Thread.sleep(30L * attempt); } catch (InterruptedException ie) { Thread.currentThread().interrupt(); throw ex; }
                    continue;
                }
                // 3) 그래도 안 되면 회원마다 짧은 트랜잭션으로 한 번씩. 잡히지 않은 회원(보통 글쓴이)은 저장된다.
                //    그사이 탈퇴한 회원 같은 다른 예외도 여기로 와서, 그 회원 때문에 나머지가 빠지지 않는다.
                eachAlone(memberIds, e, ex, deadline);
                return;
            }
        }
    }

    private void eachAlone(TreeSet<Long> memberIds, ArticleCreatedEvent e, RuntimeException first, long deadline) {
        log.warn("meal status batch failed, saving members one by one. articleId={}", e.getArticleId(), first);
        RuntimeException last = null;
        for (Long id : memberIds) {
            if (System.nanoTime() > deadline) {
                // 잡힌 회원이 많아도 응답이 상한보다 늦어지지 않게 한다
                log.warn("meal status budget {}ms exceeded, skipped from memberId={}. articleId={}",
                        budget.toMillis(), id, e.getArticleId());
                last = (last != null) ? last : first;
                break;
            }
            try {
                mealStatusService.markAteOne(id, e.getMealAtKst());
            } catch (RuntimeException ex) {
                // 잠금 실패뿐 아니라 그사이 탈퇴한 회원(MEMBER_NOT_FOUND) 같은 예외도 그 회원만 건너뛴다
                log.warn("meal status not saved. articleId={}, memberId={}", e.getArticleId(), id, ex);
                last = ex;
            }
        }
        if (last != null) throw last; // 운영에서는 afterCompletion 에서 로그로만 남는다
    }
}
