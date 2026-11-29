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
    private final ShortLockWait shortLockWait;
    private final jakarta.persistence.EntityManager em;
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
        // 행이 없을 때만 insertIfAbsent(on duplicate key update)로 만든다.
        // - save 로 만들면 동시 첫 생성이 유니크 충돌로 트랜잭션 전체를 롤백했다(TX-5).
        // - 이미 있는 행에 insertIfAbsent 를 부르면 중복 처리 뒤 기본 키 끝에 갭 잠금이 남는다.
        //   그러면 상관없는 두 글(글쓴이는 행 있음, 태그된 친구는 행 없음)이 동시에 새 행을 넣다가 교착이 났다.
        // 있으면 바로 잠금 읽기로 그 행만 잠근다. 여러 회원을 처리할 때는 부르는 쪽이 회원 id 오름차순으로 부른다.
        if (!repo.existsByMember_Id(memberId)) {
            repo.insertIfAbsent(memberId, LocalDateTime.now(clock));
        }
        // 잠금 읽기라 이 트랜잭션의 스냅샷이 아니라 최신 커밋을 본다.
        return repo.findByMemberIdForUpdate(memberId)
                .orElseThrow(() -> new CustomException(MemberErrorCode.MEMBER_NOT_FOUND));
    }

    /**
     * 여러 회원을 한 번에 "먹음" 처리(글 작성 리스너). 행은 {@link MealStatusRowCreator} 가 미리 만들어 두고,
     * 여기서는 회원 id 오름차순으로 잠금 읽기와 UPDATE만 한다. 이미 있는 행의 기록 잠금만 같은 순서로 잡아 교착이 없다.
     */
    public void markAteAll(java.util.SortedSet<Long> memberIds, LocalDateTime when) {
        // 잠금 대기는 짧게(LISTENER_LOCK_WAIT_SECONDS). 리스너는 요청 스레드에서 돌아 기본 50초를 다 기다리면 응답이 늦는다.
        shortLockWait.run(LISTENER_LOCK_WAIT_SECONDS, () -> {
            for (Long id : memberIds) ateLocked(id, when);
            em.flush(); // 대기 제한을 되돌리기 전에 UPDATE까지 보낸다
            return null;
        });
    }

    /** 한 회원만 짧은 트랜잭션으로 처리한다. 잠금 대기 초과 때 리스너가 회원마다 다시 할 때 쓴다(한 행만 잠가 교착이 없다). */
    public void markAteOne(Long memberId, LocalDateTime when) {
        shortLockWait.run(LISTENER_LOCK_WAIT_SECONDS, () -> {
            ateLocked(memberId, when);
            em.flush();
            return null;
        });
    }

    private void ateLocked(Long id, LocalDateTime when) {
        var status = repo.findByMemberIdForUpdate(id).orElseGet(() -> getOrCreate(id));
        status.ate(when);
    }

    static final int LISTENER_LOCK_WAIT_SECONDS = 5;

    /**
     * 태그를 수락했을 때. 그 식사가 지금 기록보다 늦을 때만 "먹음"으로 바꾼다.
     * 늦게 수락한 옛 글 때문에 더 최근 식사 시각이나 수동 공복 설정이 덮이지 않게 한다.
     */
    public void markAteIfLater(Long memberId, LocalDateTime when) {
        // 없는 행에 잠금 읽기를 먼저 하면 갭 잠금 뒤 insert 로 교착이 난다(#221). 있는지 보고 만든 뒤 잠근다.
        var status = getOrCreate(memberId);
        LocalDateTime last = status.getLastMealAt();
        LocalDateTime fasting = status.getManualFastingSince();
        if (last != null && !when.isAfter(last)) return;
        if (fasting != null && !when.isAfter(fasting)) return;
        status.ate(when);
    }

    public void markAte(Long memberId, LocalDateTime when) {
        var status = getOrCreate(memberId);
        status.ate(when); // lastMealAt = when, manualFastingSince = null
    }
}
