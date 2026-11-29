package com.example.timetoeat.domain.terms.repository;

import com.example.timetoeat.domain.terms.entity.MemberAgreement;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.List;

public interface MemberAgreementRepository extends JpaRepository<MemberAgreement, Long> {

    /** 항목마다 마지막 줄(지금 상태)만 */
    @Query("select a from MemberAgreement a where a.member.id = :memberId and a.id in "
            + "(select max(b.id) from MemberAgreement b where b.member.id = :memberId group by b.termsType)")
    List<MemberAgreement> findLatestOfMember(@Param("memberId") Long memberId);
}
