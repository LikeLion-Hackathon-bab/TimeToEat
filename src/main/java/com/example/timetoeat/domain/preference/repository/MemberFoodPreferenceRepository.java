package com.example.timetoeat.domain.preference.repository;

import com.example.timetoeat.domain.preference.entity.MemberFoodPreference;
import com.example.timetoeat.domain.preference.entity.PreferenceType;
import org.springframework.data.jpa.repository.EntityGraph;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.List;

public interface MemberFoodPreferenceRepository extends JpaRepository<MemberFoodPreference, Long> {

    @EntityGraph(attributePaths = "foodCode")
    List<MemberFoodPreference> findByMember_IdAndTypeOrderByFoodCode_LabelAsc(Long memberId, PreferenceType type);

    /** 여러 회원의 취향(이름 순). 회원별·종류별로 나눠 쓰면 {@link #findByMember_IdAndTypeOrderByFoodCode_LabelAsc}와 순서가 같다. */
    @EntityGraph(attributePaths = "foodCode")
    List<MemberFoodPreference> findByMember_IdInOrderByFoodCode_LabelAsc(java.util.Collection<Long> memberIds);

    void deleteByMember_IdAndType(Long memberId, PreferenceType type);

    boolean existsByMember_IdAndFoodCode_CodeAndType(Long memberId, String code, PreferenceType type);

    boolean existsByMember_Id(Long memberId);

    /** 취향 revision 해시용 "TYPE:code" 목록. */
    @Query("select concat(str(p.type), ':', p.foodCode.code) from MemberFoodPreference p where p.member.id = :memberId")
    List<String> findTypeCodesByMemberId(@Param("memberId") Long memberId);
}
