package com.example.timetoeat.domain.challenge.service;

import com.example.timetoeat.domain.challenge.dto.response.ChallengeStatusResponse;
import com.example.timetoeat.domain.challenge.entity.ChallengeRewardHistory;
import com.example.timetoeat.domain.challenge.entity.ChallengeRewardHistory.RewardType;
import com.example.timetoeat.domain.challenge.exception.ChallengeErrorCode;
import com.example.timetoeat.domain.challenge.repository.ChallengeRewardHistoryRepository;
import com.example.timetoeat.domain.member.entity.MemberEntity;
import com.example.timetoeat.domain.member.exception.MemberErrorCode;
import com.example.timetoeat.domain.member.repository.MemberJpaRepository;
import com.example.timetoeat.domain.coupon.service.CouponCommandService;
import com.example.timetoeat.global.error.exception.CustomException;
import lombok.RequiredArgsConstructor;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.beans.factory.annotation.Qualifier;

import java.time.*;

@Service
@RequiredArgsConstructor
@Transactional
public class ChallengeRewardCommandService {

    private final ChallengeQueryService challengeQueryService;
    private final ChallengeRewardHistoryRepository rewardRepo;
    private final MemberJpaRepository memberRepo;
    private final CouponCommandService couponCommandService;
    private final com.example.timetoeat.domain.reward.service.RewardStockService rewardStock;

    @Qualifier("kstClock")
    private final Clock clock;

    public void claim(Long meId, RewardType type) {
        // 0) 회원 행을 먼저 잠근다. 같은 회원의 받기를 한 줄로 세워, 뒤에 온 요청이 앞 요청의 기록을 보고 409로 끝나게 한다.
        //    자정을 걸쳐 두 번 누르면 achieved_at 이 달라 유일 제약이 못 막고, 7일 창 확인도 서로를 못 봤다(쿠폰 2장).
        //    잠금이 이 트랜잭션의 첫 읽기라야 뒤의 일반 조회가 잠금을 얻은 뒤의 커밋을 본다(MySQL REPEATABLE READ).
        MemberEntity me = memberRepo.findByIdForUpdate(meId)
                .orElseThrow(() -> new CustomException(MemberErrorCode.MEMBER_NOT_FOUND));

        // 1) 현재 보상 가능 여부 확인
        ChallengeStatusResponse status = challengeQueryService.getMyStatus(meId);
        boolean ok;
        LocalDate achievedAt;

        LocalDate today = LocalDate.now(clock);
        switch (type) {
            case WEEK -> {
                ok = status.isWeekRewardAvailable();
                achievedAt = today; // ‘오늘’ 보상 가능해졌다고 간주
            }
            case MONTH -> {
                ok = status.isMonthRewardAvailable();
                achievedAt = YearMonth.from(today).atEndOfMonth(); // 그 달의 말일
            }
            default -> throw new CustomException(ChallengeErrorCode.INVALID_REWARD_TYPE);
        }
        if (!ok) {
            // 상태 조회는 이번 주기 보상을 이미 받았으면 weekRewardAvailable=false 를 준다 → 그 경우는 '불가'가 아니라 '이미 받음'(409)
            if (type == RewardType.WEEK && rewardRepo.existsByMember_IdAndTypeAndAchievedAtBetween(
                    meId, type, ChallengeQueryService.weekClaimWindowStart(achievedAt), achievedAt)) {
                throw new CustomException(ChallengeErrorCode.ALREADY_CLAIMED);
            }
            // 월간도 받은 뒤에는 monthRewardAvailable=false 라 같은 이유로 '이미 받음'(409)
            if (type == RewardType.MONTH && rewardRepo.existsByMember_IdAndTypeAndAchievedAt(meId, type, achievedAt)) {
                throw new CustomException(ChallengeErrorCode.ALREADY_CLAIMED);
            }
            throw new CustomException(ChallengeErrorCode.REWARD_NOT_AVAILABLE);
        }

        // 3) 중복 수령 체크 (+ 레이스 대비)
        if (rewardRepo.existsByMember_IdAndTypeAndAchievedAt(meId, type, achievedAt)) {
            throw new CustomException(ChallengeErrorCode.ALREADY_CLAIMED);
        }
        // 주간 보상은 연속 7일 한 주기에 1회. 연속이 이어지는 8일째부터는 weekRewardAvailable 이 계속 true 라
        // 매일 받을 수 있었다(14일 연속이면 8장). 직전 수령 뒤 7일이 지나야 다시 받으므로 연속 N일에 최대 N/7장이고,
        // 연속이 끊기면 새 7일을 채우는 동안 이 창은 자연히 지난다.
        // 창은 앞뒤 7일이다. 자정을 걸친 두 요청은 잠금 순서와 시계 순서가 엇갈릴 수 있어(서버 여러 대의 시계 차이 포함)
        // 먼저 잠금을 얻은 쪽이 '내일' 날짜로 기록했을 수 있다. 뒤쪽 확인만으로는 그 기록을 못 본다.
        if (type == RewardType.WEEK
                && rewardRepo.existsByMember_IdAndTypeAndAchievedAtBetween(
                        meId, type, ChallengeQueryService.weekClaimWindowStart(achievedAt),
                        achievedAt.plusDays(ChallengeQueryService.WEEK_CLAIM_WINDOW_DAYS - 1L))) {
            throw new CustomException(ChallengeErrorCode.ALREADY_CLAIMED);
        }

        // 4) 기록 저장 (DB 유니크 제약으로 더블클릭 방어)
        try {
            rewardRepo.save(
                    ChallengeRewardHistory.builder()
                            .member(me)
                            .type(type)
                            .achievedAt(achievedAt)
                            .claimedAt(LocalDateTime.now(clock))
                            .build()
            );
        } catch (DataIntegrityViolationException e) {
            // 거의 동시에 눌렀을 때 유니크 제약 위반 → 이미 수령으로 간주
            throw new CustomException(ChallengeErrorCode.ALREADY_CLAIMED);
        }

        // 5) 보상 재고(#354). 없으면 409 로 끝내고 이 트랜잭션 전체(위 기록 포함)를 되돌린다 → 받은 것처럼 보이지 않는다
        String stockKey = type == RewardType.WEEK
                ? com.example.timetoeat.domain.reward.entity.RewardStock.CHALLENGE_WEEK
                : com.example.timetoeat.domain.reward.entity.RewardStock.CHALLENGE_MONTH;
        if (!rewardStock.tryTake(stockKey)) throw new CustomException(ChallengeErrorCode.REWARD_OUT_OF_STOCK);

        // 6) 쿠폰 발급(기록과 같은 트랜잭션)
        couponCommandService.issueRewardCoupon(meId, type.name());
    }
}
