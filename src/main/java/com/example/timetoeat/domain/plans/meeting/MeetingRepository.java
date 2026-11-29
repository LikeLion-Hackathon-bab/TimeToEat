package com.example.timetoeat.domain.plans.meeting;

import java.util.List;
import org.springframework.data.jpa.repository.*;
import org.springframework.data.repository.query.Param;

interface MeetingRepository extends JpaRepository<ConfirmedMeeting, Long> {
    @Modifying
    @Query(value = "insert into confirmed_meeting(post_id, restaurant) values (:id, :restaurant) on duplicate key update post_id = post_id", nativeQuery = true)
    void record(@Param("id") long id, @Param("restaurant") String restaurant);

    @Query("select m from ConfirmedMeeting m join fetch m.post p join fetch p.member where " +
           "(p.member.id = :viewer or exists (select a.id from ParticipationEntity a where a.post=p and a.member.id=:viewer)) " +
           "and (:id is null or m.postId=:id) order by p.meetingAt desc, m.postId desc")
    List<ConfirmedMeeting> visible(@Param("viewer") long viewer, @Param("id") Long id);

    /** 내가 공고 주인이거나 참여자인 확정 약속 중 만날 시각이 [from, to) 인 것. */
    @Query("select count(m) from ConfirmedMeeting m join m.post p where " +
           "(p.member.id = :viewer or exists (select a.id from ParticipationEntity a where a.post=p and a.member.id=:viewer)) " +
           "and p.meetingAt >= :from and p.meetingAt < :to and m.status = com.example.timetoeat.domain.plans.meeting.MeetingStatus.CONFIRMED")
    long countVisibleBetween(@Param("viewer") long viewer, @Param("from") java.time.LocalDateTime from,
                             @Param("to") java.time.LocalDateTime to);
}
