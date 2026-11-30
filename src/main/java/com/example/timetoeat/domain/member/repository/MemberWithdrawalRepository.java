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

    /** 카카오 연결 끊기가 남은 탈퇴(어드민 키가 있을 때만 본다). 활동 정리와 따로 돈다. */
    @Query("select w.memberId from MemberWithdrawal w " +
            "where w.kakaoUserId is not null and w.kakaoAttempts < :maxAttempts " +
            "order by w.withdrawnAt")
    List<Long> findKakaoPending(@Param("maxAttempts") int maxAttempts, org.springframework.data.domain.Pageable page);

    /** 정리가 끝났고 before 전에 탈퇴했는데 사진 원본을 아직 못 지운 탈퇴. 오래된 것부터. */
    @Query("select w.memberId from MemberWithdrawal w " +
            "where w.cleanupDoneAt is not null and w.withdrawnAt < :before " +
            "and w.photosDeletedAt is null and w.photosAttempts < :maxAttempts " +
            "order by w.withdrawnAt")
    List<Long> findPhotosPending(@Param("before") java.time.LocalDateTime before, @Param("maxAttempts") int maxAttempts, org.springframework.data.domain.Pageable page);
}
