package com.example.timetoeat.domain.member.repository;

import com.example.timetoeat.domain.member.entity.MemberWithdrawal;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.time.LocalDateTime;
import java.util.List;

public interface MemberWithdrawalRepository extends JpaRepository<MemberWithdrawal, Long> {
    /** 정리가 덜 끝난 탈퇴(정리 미완료 또는 카카오 연결 끊기 대기). 오래된 것부터. */
    @Query("select w.memberId from MemberWithdrawal w " +
            "where w.withdrawnAt < :before and w.cleanupAttempts < :maxAttempts " +
            "and (w.cleanupDoneAt is null or w.kakaoUserId is not null) order by w.withdrawnAt")
    List<Long> findPending(@Param("before") LocalDateTime before, @Param("maxAttempts") int maxAttempts,
                           org.springframework.data.domain.Pageable page);
}
