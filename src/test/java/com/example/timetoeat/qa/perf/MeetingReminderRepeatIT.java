package com.example.timetoeat.qa.perf;

import com.example.timetoeat.domain.notification.service.NotificationTriggerRecorder;
import com.example.timetoeat.domain.post.domain.Status;
import com.example.timetoeat.qa.QaIntegrationSupport;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Import;

import java.time.LocalDateTime;
import java.time.ZoneId;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 약속 리마인더는 1분마다 돈다. 이미 모두에게 확인한 약속은 다음 실행에서 명단·dedup 을 다시 읽지 않는다.
 * 두 번째 실행의 SQL 은 확정 약속 목록 3개(공고·1:1·그룹)뿐이어야 한다.
 * QueryCountIT 와 같은 설정(@AutoConfigureMockMvc + StatementCounter)이라 시험 컨텍스트를 같이 쓴다.
 */
@AutoConfigureMockMvc
@Import(StatementCounter.Config.class)
class MeetingReminderRepeatIT extends QaIntegrationSupport {
    @Autowired NotificationTriggerRecorder recorder;

    private int reminders(long receiver) {
        return jdbc.queryForObject("select count(*) from notification where receiver_id=? and type='MEETING_REMINDER'", Integer.class, receiver);
    }

    @Test
    void secondRunOnlyReadsTheConfirmedLists() {
        var now = LocalDateTime.now(ZoneId.of("Asia/Seoul")).withNano(0);
        var owner = member("반복주인"); var a = member("반복가"); var b = member("반복나");
        var soon = savePost(owner, 2, Status.CLOSED, now.minusHours(1), now.plusMinutes(20));
        jdbc.update("insert into participation(post_id, member_id) values (?, ?), (?, ?)", soon.getId(), a.getId(), soon.getId(), b.getId());
        jdbc.update("insert into confirmed_meeting(post_id, restaurant) values (?, '덮밥집')", soon.getId());
        jdbc.update("insert into invitation(inviter_id,invitee_id,status,message,created_at) values (?,?,'APPROVED','밥',now())", owner.getId(), a.getId());
        long inv = jdbc.queryForObject("select last_insert_id()", Long.class);
        jdbc.update("insert into confirmed_invitation_meeting(invitation_id,meeting_at,location,restaurant) values (?,?,?,?)",
                inv, now.plusMinutes(30), "강남", "초밥집");

        // 리마인더는 부른 스레드에서 돈다. 첫 실행이 맡긴 웹 푸시(push-* 스레드의 push_token 조회)는 세지 않는다
        StatementCounter.resetForThisThread();
        recorder.remindUpcoming();
        int first = StatementCounter.count();
        assertEquals(2, reminders(a.getId()));
        assertEquals(1, reminders(b.getId()));
        assertEquals(2, reminders(owner.getId()));

        StatementCounter.resetForThisThread();
        recorder.remindUpcoming();
        int second = StatementCounter.count();
        StatementCounter.reset();
        System.out.println("REMINDER-SQL first=" + first + " second=" + second + "\n  " + String.join("\n  ", StatementCounter.sqls()));
        assertEquals(3, second, "두 번째 실행은 확정 약속 목록 SQL 3개뿐: " + StatementCounter.sqls());
        assertTrue(first > second);
        assertEquals(2, reminders(a.getId()), "한 번만 감");
        assertEquals(2, reminders(owner.getId()));
    }
}
