package com.example.timetoeat.domain.participation.request;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.Collection;
import java.util.List;
import java.util.Optional;

public interface JoinRequestRepository extends JpaRepository<JoinRequestEntity, Long> {

    @Query("select r from JoinRequestEntity r where r.post.id = :postId and r.member.id = :memberId")
    Optional<JoinRequestEntity> findByPostAndMember(@Param("postId") Long postId, @Param("memberId") Long memberId);

    @Query("select r from JoinRequestEntity r join fetch r.member where r.post.id = :postId and r.status = :status order by r.id")
    List<JoinRequestEntity> findByPostAndStatus(@Param("postId") Long postId, @Param("status") JoinRequestStatus status);

    /** 요청한 회원의 신청(목록 화면의 '승인 대기 중' 표시용). [postId, status] */
    @Query("select r.post.id, r.status from JoinRequestEntity r where r.member.id = :memberId and r.post.id in :postIds")
    List<Object[]> findStatusesOf(@Param("memberId") Long memberId, @Param("postIds") Collection<Long> postIds);

    /** 공고별 대기 신청 수. [postId, count] */
    @Query("select r.post.id, count(r) from JoinRequestEntity r where r.status = com.example.timetoeat.domain.participation.request.JoinRequestStatus.PENDING and r.post.id in :postIds group by r.post.id")
    List<Object[]> countPending(@Param("postIds") Collection<Long> postIds);

    @Query("select r.member.id from JoinRequestEntity r where r.post.id = :postId and r.status = com.example.timetoeat.domain.participation.request.JoinRequestStatus.PENDING")
    List<Long> findPendingMemberIds(@Param("postId") Long postId);

    /** 대기 중 신청 거두기. 지운 행 수. */
    @Modifying
    @Query("delete from JoinRequestEntity r where r.post.id = :postId and r.member.id = :memberId and r.status = com.example.timetoeat.domain.participation.request.JoinRequestStatus.PENDING")
    int deletePending(@Param("postId") Long postId, @Param("memberId") Long memberId);

    /** 시간·장소 수정으로 대기 신청을 모두 푼다(바뀐 약속에 신청한 적이 없으므로). */
    @Modifying
    @Query("delete from JoinRequestEntity r where r.post.id = :postId and r.status = com.example.timetoeat.domain.participation.request.JoinRequestStatus.PENDING")
    int deleteAllPending(@Param("postId") Long postId);

    @Modifying
    @Query("delete from JoinRequestEntity r where r.post.id = :postId")
    void deleteAllByPostId(@Param("postId") Long postId);
}
