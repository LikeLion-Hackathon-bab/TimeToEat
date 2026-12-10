package com.example.timetoeat.domain.post.adap.out.persistence;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;

import java.util.List;

public interface PostRepository extends JpaRepository<PostEntity, Long> {
    @org.springframework.data.jpa.repository.Lock(jakarta.persistence.LockModeType.PESSIMISTIC_WRITE)
    @Query("select p from PostEntity p where p.id=:id")
    java.util.Optional<PostEntity> findForUpdate(@org.springframework.data.repository.query.Param("id") long id);

    // 취소된 공고(CANCELED)는 대기실이 없다: 목록·입장(RoomEntryService)에서 뺀다
    @Query("select p from PostEntity p join fetch p.member where p.status <> com.example.timetoeat.domain.post.domain.Status.OPEN " +
           "and p.status <> com.example.timetoeat.domain.post.domain.Status.CANCELED " +
           "and not exists (select m.postId from ConfirmedMeeting m where m.postId=p.id) " +
           "and p.id in :ids " +
           "and exists (select a.id from ParticipationEntity a where a.post=p) order by p.id desc")
    List<PostEntity> findWaitingRoomsAmong(@org.springframework.data.repository.query.Param("ids") java.util.Collection<Long> ids);

    /**
     * 내가 만들었거나 참여한 공고의 대기실. 공고 전체를 훑지 않도록 내 공고 id 를 색인으로 먼저 구한다
     * (공고 10만 개에서 713ms → 1ms 안쪽, #410).
     */
    default List<PostEntity> findWaitingRooms(long viewer) {
        var ids = findInvolvedPostIds(viewer);
        return ids.isEmpty() ? List.of() : findWaitingRoomsAmong(ids);
    }

    /** 내가 만든 공고와 참여한 공고 id. participation(member_id)·post(member_id) 색인만 읽는다. */
    @Query(value = "select post_id from participation where member_id = :viewer union select id from post where member_id = :viewer",
           nativeQuery = true)
    List<Long> findInvolvedPostIds(@org.springframework.data.repository.query.Param("viewer") long viewer);

    /**
     * 이 회원이 지금 모집 중인 공고가 있는지(OPEN이고 만료 전). 지연 만료로 OPEN에 남은 공고는 세지 않는다(#461).
     * 일반 읽기다. 회원 행 잠금이 트랜잭션의 첫 읽기일 때만 먼저 커밋된 공고까지 본다(공고 작성 경로).
     * 앞서 다른 읽기를 한 트랜잭션은 existsOpenByMemberLocked 를 쓴다.
     */
    @Query("SELECT count(p) > 0 FROM PostEntity p WHERE p.member.id = :memberId " +
           "AND p.status = com.example.timetoeat.domain.post.domain.Status.OPEN AND p.expiredAt > :now")
    boolean existsOpenByMember(@org.springframework.data.repository.query.Param("memberId") long memberId,
                               @org.springframework.data.repository.query.Param("now") java.time.LocalDateTime now);

    /**
     * existsOpenByMember 의 잠금 읽기(FOR SHARE). 트랜잭션 스냅샷과 상관없이 먼저 커밋된 공고를 본다.
     * 마감 공고를 다시 열 때(RoomLeaveService) 쓴다. 공고 작성은 이 행들을 잠그지 않으므로 교착이 생기지 않는다.
     */
    @Query(value = "select count(*) from post where member_id = :memberId and status = 'OPEN' and expired_at > :now for share",
           nativeQuery = true)
    long countOpenByMemberLocked(@org.springframework.data.repository.query.Param("memberId") long memberId,
                                 @org.springframework.data.repository.query.Param("now") java.time.LocalDateTime now);

    default boolean existsOpenByMemberLocked(long memberId, java.time.LocalDateTime now) {
        return countOpenByMemberLocked(memberId, now) > 0;
    }

    /**
     * 신청 가능한 공고만(OPEN이고 만료 전), 최신순. 지연 만료로 OPEN에 남은 공고도 제외한다.
     * 작성자가 정지·탈퇴(ACTIVE 아님)면 뺀다. 정지를 풀면 공고를 고치지 않아도 다시 보인다.
     */
    @Query("SELECT p FROM PostEntity p JOIN FETCH p.member w WHERE p.status = com.example.timetoeat.domain.post.domain.Status.OPEN " +
           "AND p.expiredAt > :now AND w.status = com.example.timetoeat.domain.member.entity.MemberStatus.ACTIVE " +
           "ORDER BY p.createdAt DESC, p.id DESC")
    List<PostEntity> findOpenWithMember(@org.springframework.data.repository.query.Param("now") java.time.LocalDateTime now);

    /**
     * 다시 열릴 수 있는 마감 공고: 인원이 차서 마감(FULL), 약속 확정 전, 만날 시간 전. 최신순.
     * 참여자가 모두 나가면 다시 모집하므로(RoomLeaveService) 빈자리 알림을 켤 수 있게 목록에 보여 준다.
     * 작성자가 정지·탈퇴면 뺀다(findOpenWithMember 와 같음).
     */
    @Query("SELECT p FROM PostEntity p JOIN FETCH p.member w WHERE p.status = com.example.timetoeat.domain.post.domain.Status.CLOSED " +
           "AND p.closeReason = com.example.timetoeat.domain.post.domain.CloseReason.FULL AND p.meetingAt > :now " +
           "AND w.status = com.example.timetoeat.domain.member.entity.MemberStatus.ACTIVE " +
           "AND NOT EXISTS (SELECT m.postId FROM ConfirmedMeeting m WHERE m.postId = p.id) ORDER BY p.createdAt DESC, p.id DESC")
    List<PostEntity> findReopenableFullWithMember(@org.springframework.data.repository.query.Param("now") java.time.LocalDateTime now);

    /**
     * 이 회원이 [from, to) 사이에 만날 다른 공고 밥약 id(N-B1). 참여한 공고, 또는 내가 올린 공고 중 모집 중이거나 참여자가 있는 것.
     * 취소된 공고·취소된 확정 약속·지난 약속은 빼고, exclude 공고는 세지 않는다.
     * 잠금 읽기(FOR SHARE)라 트랜잭션 스냅샷과 상관없이 먼저 커밋된 참여까지 본다. MySQL은 하위 질의를 잠금 읽기로 하지 않아
     * 하위 질의 없이 조인으로만 쓴다. 호출 전 회원 행을 잠가 같은 회원의 동시 요청을 한 줄로 세운다.
     */
    @Query(value = "(select p.id from participation x join post p on p.id = x.post_id " +
            "left join confirmed_meeting c on c.post_id = p.id " +
            "where x.member_id = :memberId and p.id <> :exclude and p.status <> 'CANCELED' " +
            "and p.meeting_at >= :from and p.meeting_at < :to and p.meeting_at > :now " +
            "and (c.post_id is null or c.status <> 'CANCELLED') for share) " +
            "union " +
            "(select h.id from post h left join participation y on y.post_id = h.id " +
            "left join confirmed_meeting c on c.post_id = h.id " +
            "where h.member_id = :memberId and h.id <> :exclude and h.status <> 'CANCELED' " +
            "and h.meeting_at >= :from and h.meeting_at < :to and h.meeting_at > :now " +
            "and ((h.status = 'OPEN' and h.expired_at > :now) or y.id is not null) " +
            "and (c.post_id is null or c.status <> 'CANCELLED') for share)",
            nativeQuery = true)
    List<Long> findOverlappingMealsLocked(@org.springframework.data.repository.query.Param("memberId") long memberId,
                                          @org.springframework.data.repository.query.Param("exclude") long exclude,
                                          @org.springframework.data.repository.query.Param("from") java.time.LocalDateTime from,
                                          @org.springframework.data.repository.query.Param("to") java.time.LocalDateTime to,
                                          @org.springframework.data.repository.query.Param("now") java.time.LocalDateTime now);

    /** 만료 시각이 지났는데 아직 OPEN인 공고 id(오래된 순). 만료 스케줄러(PostExpirySweeper)가 쓴다. */
    @Query("SELECT p.id FROM PostEntity p WHERE p.status = com.example.timetoeat.domain.post.domain.Status.OPEN " +
           "AND p.expiredAt <= :now ORDER BY p.expiredAt ASC, p.id ASC")
    List<Long> findIdsDueForExpiry(@org.springframework.data.repository.query.Param("now") java.time.LocalDateTime now,
                                   org.springframework.data.domain.Pageable page);
}
