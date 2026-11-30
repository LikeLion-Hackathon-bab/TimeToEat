package com.example.timetoeat.domain.plans.meeting;

import java.util.List;
import org.springframework.data.jpa.repository.*;
import org.springframework.data.repository.query.Param;

interface MeetingRepository extends JpaRepository<ConfirmedMeeting, Long> {
    @Modifying
    @Query(value = "insert into confirmed_meeting(post_id, restaurant) values (:id, :restaurant) on duplicate key update post_id = post_id", nativeQuery = true)
    void record(@Param("id") long id, @Param("restaurant") String restaurant);

    @Query("select m from ConfirmedMeeting m join fetch m.post p join fetch p.member where " +
           "p.id in :ids and (:id is null or m.postId=:id) order by p.meetingAt desc, m.postId desc")
    List<ConfirmedMeeting> visibleAmong(@Param("ids") java.util.Collection<Long> ids, @Param("id") Long id);

    /**
     * 내가 만들었거나 참여한 공고의 확정 약속. 확정 약속 전체를 훑지 않도록 내 공고 id 를 색인으로 먼저 구한다
     * (확정 약속 5만 개에서 239ms, #410).
     */
    default List<ConfirmedMeeting> visible(long viewer, Long id) {
        var ids = involvedPostIds(viewer);
        return ids.isEmpty() ? List.of() : visibleAmong(ids, id);
    }

    @Query(value = "select post_id from participation where member_id = :viewer union select id from post where member_id = :viewer",
           nativeQuery = true)
    List<Long> involvedPostIds(@Param("viewer") long viewer);

    /** 내가 공고 주인이거나 참여자인 확정 약속 중 만날 시각이 [from, to) 인 것. */
    default long countVisibleBetween(long viewer, java.time.LocalDateTime from, java.time.LocalDateTime to) {
        var ids = involvedPostIds(viewer);
        return ids.isEmpty() ? 0 : countAmongBetween(ids, from, to);
    }

    @Query("select count(m) from ConfirmedMeeting m join m.post p where p.id in :ids " +
           "and p.meetingAt >= :from and p.meetingAt < :to and m.status = com.example.timetoeat.domain.plans.meeting.MeetingStatus.CONFIRMED")
    long countAmongBetween(@Param("ids") java.util.Collection<Long> ids, @Param("from") java.time.LocalDateTime from,
                           @Param("to") java.time.LocalDateTime to);
}
