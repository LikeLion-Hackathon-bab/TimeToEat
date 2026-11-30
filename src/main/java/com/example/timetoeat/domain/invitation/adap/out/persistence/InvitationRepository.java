package com.example.timetoeat.domain.invitation.adap.out.persistence;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.List;

public interface InvitationRepository extends JpaRepository<InvitationEntity, Long> {
    @Query(""" 
            SELECT i From InvitationEntity i
            JOIN FETCH i.inviter
            WHERE i.invitee.id = :inviteeId AND i.status = com.example.timetoeat.domain.invitation.domain.InvitationStatus.PENDING
              AND i.expiresAt > :now
            ORDER BY i.id DESC
            """)
    List<InvitationEntity> findInviterByInvitee(@Param("inviteeId") Long inviteeId, @Param("now") java.time.LocalDateTime now);

    /** 보낸 초대(#344). since 뒤에 보낸 것만, 최근 것부터. */
    @Query("""
            SELECT i FROM InvitationEntity i
            JOIN FETCH i.invitee
            WHERE i.inviter.id = :inviterId AND i.createdAt >= :since
            ORDER BY i.id DESC
            """)
    List<InvitationEntity> findSentByInviter(@Param("inviterId") Long inviterId,
                                             @Param("since") java.time.LocalDateTime since,
                                             org.springframework.data.domain.Pageable page);

    @Query("SELECT i FROM InvitationEntity i JOIN FETCH i.inviter JOIN FETCH i.invitee WHERE i.id = :id")
    java.util.Optional<InvitationEntity> findWithMembers(@Param("id") Long id);

    @Query("""
            select i.id from InvitationEntity i
            where i.status = com.example.timetoeat.domain.invitation.domain.InvitationStatus.APPROVED
              and (i.inviter.id = :viewer or i.invitee.id = :viewer)
              and not exists (select c.invitationId from com.example.timetoeat.domain.plans.meeting.ConfirmedInvitationMeeting c
                              where c.invitationId = i.id)
              and not exists (select gm.invitationId from com.example.timetoeat.domain.invitation.group.InvitationGroupMemberEntity gm
                              where gm.invitationId = i.id)
            order by i.id desc
            """)
    List<Long> findAcceptedRoomIds(@Param("viewer") Long viewer);
    @org.springframework.data.jpa.repository.Modifying
    @Query("""
            update InvitationEntity i set i.status = :status
            where i.id = :id and i.status = com.example.timetoeat.domain.invitation.domain.InvitationStatus.PENDING
              and i.expiresAt > :now
            """)
    int resolvePending(@Param("id") Long id,
                       @Param("status") com.example.timetoeat.domain.invitation.domain.InvitationStatus status,
                       @Param("now") java.time.LocalDateTime now);

    /** 대기 중 초대를 보낸 사람이 취소(#344). 마감 전이고 아직 대기 중일 때만 1. 수락·거절과 동시에 오면 한쪽만 바뀐다. */
    @org.springframework.data.jpa.repository.Modifying(clearAutomatically = true)
    @Query("""
            update InvitationEntity i set i.status = com.example.timetoeat.domain.invitation.domain.InvitationStatus.CANCELLED
            where i.id = :id and i.inviter.id = :inviterId
              and i.status = com.example.timetoeat.domain.invitation.domain.InvitationStatus.PENDING
              and i.expiresAt > :now
            """)
    int cancelPending(@Param("id") Long id, @Param("inviterId") Long inviterId, @Param("now") java.time.LocalDateTime now);

    /** 마감이 지난 대기 중 초대를 EXPIRED 로(#344). 스케줄러가 부른다. */
    @org.springframework.data.jpa.repository.Modifying(clearAutomatically = true)
    @Query("""
            update InvitationEntity i set i.status = com.example.timetoeat.domain.invitation.domain.InvitationStatus.EXPIRED
            where i.status = com.example.timetoeat.domain.invitation.domain.InvitationStatus.PENDING and i.expiresAt <= :now
            """)
    int expireDue(@Param("now") java.time.LocalDateTime now);

    /** 같은 보낸이→받는이의 마감 지난 대기 초대를 EXPIRED 로. 다시 초대하기 전에 부른다(유일 인덱스가 PENDING 1건만 허용). */
    @org.springframework.data.jpa.repository.Modifying(clearAutomatically = true)
    @Query("""
            update InvitationEntity i set i.status = com.example.timetoeat.domain.invitation.domain.InvitationStatus.EXPIRED
            where i.inviter.id = :inviterId and i.invitee.id = :inviteeId
              and i.status = com.example.timetoeat.domain.invitation.domain.InvitationStatus.PENDING and i.expiresAt <= :now
            """)
    int expireDuePair(@Param("inviterId") Long inviterId, @Param("inviteeId") Long inviteeId,
                      @Param("now") java.time.LocalDateTime now);

    @org.springframework.data.jpa.repository.Lock(jakarta.persistence.LockModeType.PESSIMISTIC_WRITE)
    @Query("select i from InvitationEntity i where i.id = :id") // member 행은 잠그지 않는다(A→B·B→A 동시 결과 데드락)
    java.util.Optional<InvitationEntity> findForUpdate(@Param("id") Long id);

    @org.springframework.data.jpa.repository.Modifying(clearAutomatically = true)
    @Query("""
            update InvitationEntity i set i.status = com.example.timetoeat.domain.invitation.domain.InvitationStatus.CANCELLED
            where i.id = :id and i.status = com.example.timetoeat.domain.invitation.domain.InvitationStatus.APPROVED
            """)
    int cancelApproved(@Param("id") Long id);

    /** 초대 전송 직렬화용. 작은 id부터 잠가(ORDER BY id) 반대 방향 동시 전송에서도 교착이 없다. */
    @Query(value = "select id from member where id in (:low, :high) order by id for update", nativeQuery = true)
    List<Long> lockMembersInIdOrder(@Param("low") Long low, @Param("high") Long high);

    /** 그룹 초대 전송 직렬화용(#399). 보낸 사람과 받는 사람 모두를 작은 id부터 잠근다(1:1 전송과 같은 순서). */
    @Query(value = "select id from member where id in (:ids) order by id for update", nativeQuery = true)
    List<Long> lockMembersInIdOrder(@Param("ids") java.util.Collection<Long> ids);

    @Query("""
            select count(i) > 0 from InvitationEntity i
            where i.inviter.id = :inviterId and i.invitee.id = :inviteeId
              and i.status = com.example.timetoeat.domain.invitation.domain.InvitationStatus.PENDING
            """)
    boolean existsPending(@Param("inviterId") Long inviterId, @Param("inviteeId") Long inviteeId);

    /** 같은 보낸이→받는이로 since 뒤에 만든 초대 수(취소·만료 포함). 재전송 횟수 제한에 쓴다. */
    @Query("""
            select count(i) from InvitationEntity i
            where i.inviter.id = :inviterId and i.invitee.id = :inviteeId and i.createdAt >= :since
            """)
    long countSentSince(@Param("inviterId") Long inviterId, @Param("inviteeId") Long inviteeId,
                        @Param("since") java.time.LocalDateTime since);

    /** 두 회원 사이에 대기·수락 상태 초대가 있는지(방향 무관). 알레르기 공개 범위(같은 방 상대) 판단에 쓴다. */
    @Query("""
            select count(i) > 0 from InvitationEntity i
            where ((i.inviter.id = :a and i.invitee.id = :b) or (i.inviter.id = :b and i.invitee.id = :a))
              and i.status in (com.example.timetoeat.domain.invitation.domain.InvitationStatus.PENDING,
                               com.example.timetoeat.domain.invitation.domain.InvitationStatus.APPROVED)
            """)
    boolean existsActiveBetween(@Param("a") Long a, @Param("b") Long b);
}
