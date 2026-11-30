package com.example.timetoeat.domain.merchant.repository;

import com.example.timetoeat.domain.merchant.entity.MerchantStaff;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.Optional;

public interface MerchantStaffRepository extends JpaRepository<MerchantStaff, Long> {

    @Query("select s from MerchantStaff s join fetch s.merchant where s.member.id = :memberId")
    Optional<MerchantStaff> findByMemberId(@Param("memberId") Long memberId);
}
