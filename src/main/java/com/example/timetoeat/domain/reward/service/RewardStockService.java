package com.example.timetoeat.domain.reward.service;

import com.example.timetoeat.domain.reward.repository.RewardStockRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/**
 * 보상 재고 한 개를 가져간다(#354). 예외를 던지지 않고 true/false 만 돌려준다.
 * 부른 쪽 트랜잭션에 묶이므로, 그 뒤 쿠폰 저장이 실패해 롤백되면 가져간 수량도 되돌아간다.
 */
@Service
@RequiredArgsConstructor
@Transactional(propagation = Propagation.MANDATORY)
public class RewardStockService {

    private final RewardStockRepository stocks;

    /** 재고 행이 없으면 제한 없음(true). 있으면 남은 수량이 있을 때만 true. */
    public boolean tryTake(String rewardKey) {
        if (!stocks.existsById(rewardKey)) return true;
        return stocks.takeOne(rewardKey) == 1;
    }
}
