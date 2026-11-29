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

    @Modifying(flushAutomatically = true)
    @Query("delete from MemberCustomFood f where f.member.id = :memberId and f.type = :type")
    int deleteAllOfMember(@Param("memberId") Long memberId, @Param("type") PreferenceType type);
}
