package com.example.timetoeat.domain.meal.repository;

import com.example.timetoeat.domain.meal.entity.MemberMealStatus;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.List;
import java.util.Optional;

public interface MemberMealStatusRepository extends JpaRepository<MemberMealStatus, Long> {

    Optional<MemberMealStatus> findByMember_Id(Long memberId);

    List<MemberMealStatus> findByMember_IdIn(java.util.Collection<Long> ids);

    /**
     * 상태 행이 없을 때만 만든다(uk_meal_member). 두 요청이 동시에 처음 만들어도 충돌 예외가 없다(TX-5).
     * 앞에서 바꾼 다른 회원의 상태가 지워지지 않게 영속성 컨텍스트는 비우지 않는다.
     */
    @Modifying(flushAutomatically = true)
    @Query(value = "insert ignore into member_meal_status (member_id, created_at, updated_at) values (:memberId, :now, :now)",
            nativeQuery = true)
    int insertIfAbsent(@Param("memberId") Long memberId, @Param("now") java.time.LocalDateTime now);
}