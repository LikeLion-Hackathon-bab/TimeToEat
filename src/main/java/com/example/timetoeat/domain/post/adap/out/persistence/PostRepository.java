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

    /** 신청 가능한 공고만(OPEN이고 만료 전), 최신순. 지연 만료로 OPEN에 남은 공고도 제외한다. */
    @Query("SELECT p FROM PostEntity p JOIN FETCH p.member WHERE p.status = com.example.timetoeat.domain.post.domain.Status.OPEN " +
           "AND p.expiredAt > :now ORDER BY p.createdAt DESC, p.id DESC")
    List<PostEntity> findOpenWithMember(@org.springframework.data.repository.query.Param("now") java.time.LocalDateTime now);

    /**
     * 다시 열릴 수 있는 마감 공고: 인원이 차서 마감(FULL), 약속 확정 전, 만날 시간 전. 최신순.
     * 참여자가 모두 나가면 다시 모집하므로(RoomLeaveService) 빈자리 알림을 켤 수 있게 목록에 보여 준다.
     */
    @Query("SELECT p FROM PostEntity p JOIN FETCH p.member WHERE p.status = com.example.timetoeat.domain.post.domain.Status.CLOSED " +
           "AND p.closeReason = com.example.timetoeat.domain.post.domain.CloseReason.FULL AND p.meetingAt > :now " +
           "AND NOT EXISTS (SELECT m.postId FROM ConfirmedMeeting m WHERE m.postId = p.id) ORDER BY p.createdAt DESC, p.id DESC")
    List<PostEntity> findReopenableFullWithMember(@org.springframework.data.repository.query.Param("now") java.time.LocalDateTime now);

    /** 만료 시각이 지났는데 아직 OPEN인 공고 id(오래된 순). 만료 스케줄러(PostExpirySweeper)가 쓴다. */
    @Query("SELECT p.id FROM PostEntity p WHERE p.status = com.example.timetoeat.domain.post.domain.Status.OPEN " +
           "AND p.expiredAt <= :now ORDER BY p.expiredAt ASC, p.id ASC")
    List<Long> findIdsDueForExpiry(@org.springframework.data.repository.query.Param("now") java.time.LocalDateTime now,
                                   org.springframework.data.domain.Pageable page);
}
