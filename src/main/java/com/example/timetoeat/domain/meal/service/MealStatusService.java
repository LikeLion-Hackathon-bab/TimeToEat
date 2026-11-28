// src/main/java/com/example/timetoeat/domain/meal/service/MealStatusService.java
package com.example.timetoeat.domain.meal.service;

import com.example.timetoeat.domain.meal.dto.request.UpdateMealStatusRequest.Action;
import com.example.timetoeat.domain.meal.dto.response.MealStatusResponse;
import com.example.timetoeat.domain.meal.entity.MemberMealStatus;
import com.example.timetoeat.domain.meal.repository.MemberMealStatusRepository;
import com.example.timetoeat.domain.member.exception.MemberErrorCode;
import com.example.timetoeat.domain.member.repository.MemberJpaRepository;
import com.example.timetoeat.global.error.exception.CustomException;
import lombok.RequiredArgsConstructor;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.*;

@Service
@RequiredArgsConstructor
@Transactional
public class MealStatusService {

    private static final Duration WINDOW = Duration.ofHours(4);

    private final MemberMealStatusRepository repo;
    private final MemberJpaRepository memberRepo;
    @Qualifier("kstClock")
    private final Clock clock;

    // 게시글 작성/태그에 의해 "먹음" 처리
    public void markAte(Long memberId) {
        var now = LocalDateTime.now(clock);
        var status = getOrCreate(memberId);
        status.ate(now);
    }

    // 토글 API: ATE_NOW / SET_OFF
    public void update(Long memberId, Action action) {
        var status = getOrCreate(memberId);
        var now = LocalDateTime.now(clock);
        switch (action) {
            case ATE_NOW -> status.ate(now);
            case SET_OFF -> status.setManualFasting(now);
        }
    }

    @Transactional(readOnly = true)
    public MealStatusResponse getMyStatus(Long memberId) {
        var now = LocalDateTime.now(clock);
        var sOpt = repo.findByMember_Id(memberId);
        if (sOpt.isEmpty()) {
            // 기록이 없으면 공복 상태로 간주(0시간 공복)
            return MealStatusResponse.fasting(null, 0, 0);
        }
        var s = sOpt.get();
        LocalDateTime base = s.getLastMealAt();
        // 수동 OFF가 더 최근이면 그 시점부터 공복으로 간주
        if (s.getManualFastingSince() != null
                && (base == null || s.getManualFastingSince().isAfter(base))) {
            base = s.getManualFastingSince();
            long mins = Duration.between(base, now).toMinutes();
            return MealStatusResponse.fasting(s.getLastMealAt(), mins, mins / 60);
        }

        if (base == null) {
            long mins = 0;
            return MealStatusResponse.fasting(null, mins, mins / 60);
        }

        LocalDateTime offAt = base.plus(WINDOW);
        if (now.isBefore(offAt)) {
            long secLeft = Duration.between(now, offAt).toSeconds();
            return MealStatusResponse.fed(s.getLastMealAt(), secLeft);
        } else {
            long mins = Duration.between(base, now).toMinutes();
            return MealStatusResponse.fasting(s.getLastMealAt(), mins, mins / 60);
        }
    }

    private MemberMealStatus getOrCreate(Long memberId) {
        if (!memberRepo.existsById(memberId)) throw new CustomException(MemberErrorCode.MEMBER_NOT_FOUND);
        // 행이 있든 없든 insertIfAbsent(on duplicate key update) 한 번으로 그 행의 배타 잠금을 바로 잡는다.
        // - save 로 만들면 동시 첫 생성이 유니크 충돌로 트랜잭션 전체를 롤백했다(TX-5).
        // - 일반 조회 뒤 수정하면 잠금이 커밋 직전 UPDATE 때 잡혀, 서로 태그한 두 친구가 동시에 올릴 때 교착이 났다.
        //   잠금 읽기(for update)를 먼저 하면 행이 없을 때 갭 잠금끼리 엇갈려 첫 생성에서 교착이 난다.
        // 여러 회원을 처리할 때는 부르는 쪽이 회원 id 오름차순으로 부른다.
        repo.insertIfAbsent(memberId, LocalDateTime.now(clock));
        // 잠금 읽기라 이 트랜잭션의 스냅샷이 아니라 최신 커밋을 본다.
        return repo.findByMemberIdForUpdate(memberId)
                .orElseThrow(() -> new CustomException(MemberErrorCode.MEMBER_NOT_FOUND));
    }

    public void markAte(Long memberId, LocalDateTime when) {
        var status = getOrCreate(memberId);
        status.ate(when); // lastMealAt = when, manualFastingSince = null
    }
}
