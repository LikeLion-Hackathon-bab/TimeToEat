package com.example.timetoeat.domain.post.application.service;

import com.example.timetoeat.domain.member.repository.MemberJpaRepository;
import com.example.timetoeat.domain.post.adap.out.persistence.PostRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

import java.time.Clock;
import java.time.Duration;
import java.time.LocalDateTime;

/**
 * 같은 시간대 밥약은 한 사람당 하나(N-B1). 만날 시간 앞뒤 2시간 안에 다른 공고 밥약(참여했거나, 올려서 모집 중·참여자 있음)이
 * 있으면 공고 작성·참여·신청·승인을 409로 막는다. 한 끼 식사와 이동 시간을 생각한 폭이다.
 *
 * 회원 행을 잠가 같은 회원의 동시 참여를 한 줄로 세우고, 찾기는 잠금 읽기라 먼저 커밋된 참여를 본다.
 * 초대(친구끼리 직접 정한 약속)는 세지 않는다.
 *
 * 잠금 순서 규칙: 회원 행 → 공고 행. 이 검사는 회원 행을 잡은 뒤 그 회원의 공고를 FOR SHARE 로 읽는다.
 * 그래서 부르는 쪽은 공고 행을 잠그기 전에 이 회원 행을 먼저 잠가야 한다(작성·참여·승인·수정·대기실 나가기·탈퇴가 같다).
 * 공고를 먼저 잡고 여기 오면, 그 회원의 공고를 잡은 채 회원 행을 기다리는 다른 요청과 교착이 난다(#547 남은 경로).
 */
@Component
@RequiredArgsConstructor
public class MealTimeOverlapGuard {
    static final Duration GAP = Duration.ofHours(2);
    public static final String OVERLAP = "같은 시간대에 다른 밥약이 있습니다.";
    public static final String APPLICANT_OVERLAP = "같은 시간대에 다른 밥약이 있는 신청입니다.";

    private final MemberJpaRepository members;
    private final PostRepository posts;
    private final Clock clock;

    /** 겹치는 밥약이 있으면 409. exclude 는 지금 다루는 공고(없으면 0). */
    @Transactional(propagation = Propagation.MANDATORY)
    public void requireFree(long memberId, LocalDateTime meetingAt, long exclude, String reason) {
        if (overlaps(memberId, meetingAt, exclude)) throw new ResponseStatusException(HttpStatus.CONFLICT, reason);
    }

    @Transactional(propagation = Propagation.MANDATORY)
    public boolean overlaps(long memberId, LocalDateTime meetingAt, long exclude) {
        members.findByIdForUpdate(memberId); // 보통 부른 쪽이 이미 잡았다. 다시 잡아도 같은 트랜잭션이라 기다리지 않는다
        LocalDateTime now = LocalDateTime.now(clock);
        // 경계는 열린 구간: 정확히 2시간 떨어진 약속은 겹치지 않는다
        return !posts.findOverlappingMealsLocked(memberId, exclude,
                meetingAt.minus(GAP).plusNanos(1000), meetingAt.plus(GAP), now).isEmpty();
    }
}
