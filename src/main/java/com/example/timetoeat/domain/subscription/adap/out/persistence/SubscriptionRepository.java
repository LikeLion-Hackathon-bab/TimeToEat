package com.example.timetoeat.domain.subscription.adap.out.persistence;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.List;

public interface SubscriptionRepository extends JpaRepository<SubscriptionEntity, Long> {

    @Query("SELECT COUNT(S) > 0 FROM SubscriptionEntity S WHERE S.member.id = :memberId AND S.post.id = :postId")
    boolean checkSubscriptionExist(@Param("memberId") Long memberId, @Param("postId") Long postId);

    @Query("SELECT S.member.id FROM SubscriptionEntity S WHERE S.post.id = :postId")
    List<Long> findMemberIdsByPostId(@Param("postId") Long postId);

    @org.springframework.data.jpa.repository.Modifying
    @Query("DELETE FROM SubscriptionEntity S WHERE S.post.id = :postId")
    void deleteAllByPostId(@Param("postId") Long postId);

    /** 구독 끄기. 지운 행 수(없으면 0). */
    @org.springframework.data.jpa.repository.Modifying
    @Query("DELETE FROM SubscriptionEntity S WHERE S.post.id = :postId AND S.member.id = :memberId")
    int deleteByPostAndMember(@Param("postId") Long postId, @Param("memberId") Long memberId);

    /** 회원이 켜 둔 빈자리 알림 중 아직 쓸모 있는 것(모집 중·마감이고 만날 시간 전) 수. 회원당 상한 검사용. */
    @Query("SELECT COUNT(S) FROM SubscriptionEntity S WHERE S.member.id = :memberId " +
            "AND S.post.status IN (com.example.timetoeat.domain.post.domain.Status.OPEN, com.example.timetoeat.domain.post.domain.Status.CLOSED) " +
            "AND S.post.meetingAt > :now")
    long countLive(@Param("memberId") Long memberId, @Param("now") java.time.LocalDateTime now);

    /** 요청한 회원이 구독한 공고 id(목록 표시용). */
    @Query("SELECT S.post.id FROM SubscriptionEntity S WHERE S.member.id = :memberId AND S.post.id IN :postIds")
    List<Long> findSubscribedPostIds(@Param("memberId") Long memberId, @Param("postIds") java.util.Collection<Long> postIds);

    /**
     * 빈자리 알림 차례 잡기: 마지막 알림이 since 보다 오래됐거나 없을 때만 now 로 바꾼다.
     * 바뀐 행이 1이면 이 스레드가 보낸다(동시에 두 번 불려도 한 번만 1).
     */
    @org.springframework.transaction.annotation.Transactional
    @org.springframework.data.jpa.repository.Modifying
    @Query("UPDATE SubscriptionEntity S SET S.notifiedAt = :now WHERE S.post.id = :postId AND S.member.id = :memberId " +
            "AND (S.notifiedAt IS NULL OR S.notifiedAt < :since)")
    int claimSeatAlert(@Param("postId") Long postId, @Param("memberId") Long memberId,
                       @Param("now") java.time.LocalDateTime now, @Param("since") java.time.LocalDateTime since);
}
