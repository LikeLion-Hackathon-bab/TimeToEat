package com.example.timetoeat.domain.preference.repository;

import com.example.timetoeat.domain.preference.entity.MemberCustomAllergy;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.List;

public interface MemberCustomAllergyRepository extends JpaRepository<MemberCustomAllergy, Long> {

    List<MemberCustomAllergy> findByMember_IdOrderBySortOrderAscIdAsc(Long memberId);

    /** 여러 회원의 직접 적은 알레르기(순서대로). 회원별로 나누면 위 메서드와 순서가 같다. */
    List<MemberCustomAllergy> findByMember_IdInOrderBySortOrderAscIdAsc(java.util.Collection<Long> memberIds);

    @Modifying(flushAutomatically = true)
    @Query("delete from MemberCustomAllergy a where a.member.id = :memberId")
    int deleteAllOfMember(@Param("memberId") Long memberId);

    @Query("select a.label from MemberCustomAllergy a where a.member.id = :memberId")
    List<String> findLabelsByMemberId(@Param("memberId") Long memberId);
}
