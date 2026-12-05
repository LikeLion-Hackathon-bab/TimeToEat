package com.example.timetoeat.domain.preference.repository;

import com.example.timetoeat.domain.preference.entity.MemberCustomFood;
import com.example.timetoeat.domain.preference.entity.PreferenceType;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.List;

public interface MemberCustomFoodRepository extends JpaRepository<MemberCustomFood, Long> {

    List<MemberCustomFood> findByMember_IdAndTypeOrderBySortOrderAscIdAsc(Long memberId, PreferenceType type);

    /** 여러 회원의 직접 적은 음식(순서대로). 회원별·종류별로 나누면 위 메서드와 순서가 같다. */
    List<MemberCustomFood> findByMember_IdInOrderBySortOrderAscIdAsc(java.util.Collection<Long> memberIds);

    @Modifying(flushAutomatically = true)
    @Query("delete from MemberCustomFood f where f.member.id = :memberId and f.type = :type")
    int deleteAllOfMember(@Param("memberId") Long memberId, @Param("type") PreferenceType type);
}
