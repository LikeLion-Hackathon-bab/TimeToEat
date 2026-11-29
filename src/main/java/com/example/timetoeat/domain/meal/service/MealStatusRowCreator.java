package com.example.timetoeat.domain.meal.service;

import com.example.timetoeat.domain.meal.repository.MemberMealStatusRepository;
import com.example.timetoeat.domain.member.repository.MemberJpaRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import java.time.Clock;
import java.time.LocalDateTime;

/**
 * 식사 상태 행을 회원마다 따로 커밋해 먼저 만든다(#221).
 * 여러 회원의 행을 한 트랜잭션에서 만들면, insert … on duplicate key update 가 표 끝에 거는 잠금과
 * 다른 요청의 새 행 insert 가 엇갈려 회원 id 순서로 잠가도 교착이 났다.
 */
@Component
@RequiredArgsConstructor
public class MealStatusRowCreator {

    private final MemberMealStatusRepository repo;
    private final MemberJpaRepository memberRepo;
    private final ShortLockWait shortLockWait;
    @Qualifier("kstClock")
    private final Clock clock;

    /** 없는 회원이면 아무것도 하지 않는다(뒤의 처리에서 MEMBER_NOT_FOUND). */
    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public void ensureRow(Long memberId) {
        if (repo.existsByMember_Id(memberId) || !memberRepo.existsById(memberId)) return;
        // 짧은 트랜잭션이 바로 커밋해서, 중복 처리 때 남는 기본 키 끝 갭 잠금도 곧 풀린다.
        // 다른 요청의 커밋 안 된 insert 와 겹치면 기다린다. 요청 스레드라 기본 50초 대신 짧게 기다린다.
        shortLockWait.run(MealStatusService.LISTENER_LOCK_WAIT_SECONDS, () -> {
            repo.insertIfAbsent(memberId, LocalDateTime.now(clock));
            return null;
        });
    }
}
