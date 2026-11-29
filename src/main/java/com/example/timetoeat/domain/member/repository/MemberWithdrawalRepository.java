package com.example.timetoeat.domain.member.repository;

import com.example.timetoeat.domain.member.entity.MemberWithdrawal;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.time.LocalDateTime;
import java.util.List;

public interface MemberWithdrawalRepository extends JpaRepository<MemberWithdrawal, Long> {
    /** 활동 정리가 덜 끝난 탈퇴. 오래된 것부터. */
    @Query("select w.memberId from MemberWithdrawal w " +
            "where w.withdrawnAt < :before and w.cleanupAttempts < :maxAttempts " +
            "and w.cleanupDoneAt is null order by w.withdrawnAt")
    List<Long> findPending(@Param("before") LocalDateTime before, @Param("maxAttempts") int maxAttempts,
                           org.springframework.data.domain.Pageable page);

    /** 활동 정리는 끝났고 카카오 연결 끊기만 남은 탈퇴(어드민 키가 있을 때만 본다). */
    @Query("select w.memberId from MemberWithdrawal w " +
            "where w.cleanupDoneAt is not null and w.kakaoUserId is not null and w.kakaoAttempts < :maxAttempts " +
            "order by w.withdrawnAt")
    List<Long> findKakaoPending(@Param("maxAttempts") int maxAttempts, org.springframework.data.domain.Pageable page);
}
