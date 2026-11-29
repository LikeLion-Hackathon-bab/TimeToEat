package com.example.timetoeat.domain.plans.meeting;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.time.LocalDateTime;
import java.util.Collection;
import java.util.List;

interface MeetingAttendanceRepository extends JpaRepository<MeetingAttendance, Long> {
    /** 본인 기록을 넣거나 바꾼다. 같은 요청을 다시 보내도 한 줄(유일 키). */
    @Modifying
    @Query(value = "insert into meeting_attendance(kind, meeting_id, member_id, attended, responded_at) " +
            "values (:kind, :meetingId, :memberId, :attended, :at) " +
            "on duplicate key update attended = values(attended), responded_at = values(responded_at)",
            nativeQuery = true)
    void upsert(@Param("kind") String kind, @Param("meetingId") long meetingId, @Param("memberId") long memberId,
                @Param("attended") boolean attended, @Param("at") LocalDateTime at);

    List<MeetingAttendance> findByKindAndMeetingIdIn(String kind, Collection<Long> meetingIds);
}
