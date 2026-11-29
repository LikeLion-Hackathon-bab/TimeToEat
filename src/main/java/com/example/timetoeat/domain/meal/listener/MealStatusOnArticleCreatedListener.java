package com.example.timetoeat.domain.meal.listener;

import com.example.timetoeat.domain.article.event.ArticleCreatedEvent;
import com.example.timetoeat.domain.article.repository.ArticleTagRepository;
import com.example.timetoeat.domain.meal.service.MealStatusService;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.event.TransactionalEventListener;
import org.springframework.transaction.event.TransactionPhase;

import java.util.TreeSet;

@Component
@RequiredArgsConstructor
public class MealStatusOnArticleCreatedListener {

    private final MealStatusService mealStatusService;
    private final ArticleTagRepository tagRepository;

    // ArticleCommandService#createArticle() 에서 발행되는 이벤트를 AFTER_COMMIT에 처리
    // AFTER_COMMIT 시점의 REQUIRED 호출은 이미 커밋된 트랜잭션에 참여해 쓰기가 사라진다(F81).
    // 새 트랜잭션으로 글쓴이·태그된 멤버의 식사 상태를 한 번에 커밋한다.
    @TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT)
    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public void handle(ArticleCreatedEvent e) {
        // 글쓴이와 태그된 멤버 모두 ON. 회원 id 오름차순으로 잠근다.
        // 글쓴이→태그 순이면, 서로를 태그한 두 친구가 동시에 올릴 때 서로의 행을 기다리며 교착이 났다.
        var memberIds = new TreeSet<Long>(tagRepository.findTaggedMemberIdsByArticleId(e.getArticleId()));
        memberIds.add(e.getAuthorId());
        memberIds.forEach(id -> mealStatusService.markAte(id, e.getMealAtKst()));
    }
}
