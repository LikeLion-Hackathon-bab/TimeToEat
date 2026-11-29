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

    /** 엔티티를 읽지 않고 행이 있는지만 본다(영속성 컨텍스트에 옛 스냅샷 엔티티를 남기지 않는다). */
    boolean existsByMember_Id(Long memberId);

    List<MemberMealStatus> findByMember_IdIn(java.util.Collection<Long> ids);

    /** 잠금 읽기는 MySQL 반복 읽기 스냅샷이 아니라 최신 커밋을 본다. insertIfAbsent 바로 뒤에 쓴다. */
    @org.springframework.data.jpa.repository.Lock(jakarta.persistence.LockModeType.PESSIMISTIC_WRITE)
    @Query("select s from MemberMealStatus s where s.member.id = :memberId")
    Optional<MemberMealStatus> findByMemberIdForUpdate(@Param("memberId") Long memberId);

    /**
     * 상태 행이 없을 때만 만든다(uk_meal_member). insert ignore 는 중복 행에 공유 잠금만 걸어 뒤의 잠금 읽기와 교착이 났다. on duplicate key update 는 배타 잠금을 바로 잡는다. 두 요청이 동시에 처음 만들어도 충돌 예외가 없다(TX-5).
     * 앞에서 바꾼 다른 회원의 상태가 지워지지 않게 영속성 컨텍스트는 비우지 않는다.
     */
    @Modifying(flushAutomatically = true)
    @Query(value = "insert into member_meal_status (member_id, created_at, updated_at) values (:memberId, :now, :now) "
            + "on duplicate key update member_id = member_id",
            nativeQuery = true)
    int insertIfAbsent(@Param("memberId") Long memberId, @Param("now") java.time.LocalDateTime now);
}