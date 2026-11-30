package com.example.timetoeat.domain.reward.repository;

import com.example.timetoeat.domain.reward.entity.RewardStock;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface RewardStockRepository extends JpaRepository<RewardStock, String> {

    /** 남은 수량이 있을 때만 1 늘린다(조건부 UPDATE). 동시에 여러 요청이 와도 총수량을 넘지 않는다. */
    @Modifying(flushAutomatically = true)
    @Query("update RewardStock s set s.issuedCount = s.issuedCount + 1 "
            + "where s.rewardKey = :key and s.issuedCount < s.totalQuantity")
    int takeOne(@Param("key") String key);
}
