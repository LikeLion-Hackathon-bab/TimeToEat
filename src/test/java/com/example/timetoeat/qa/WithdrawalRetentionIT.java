package com.example.timetoeat.qa;

import com.example.timetoeat.domain.member.service.WithdrawalDataEraser;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import static org.junit.jupiter.api.Assertions.*;

/** 개인정보 처리방침 2번에 적은 대로 탈퇴 때 내가 한 차단·친구 끊기·알림 설정은 지우고 신고 행은 내용만 지운다. */
class WithdrawalRetentionIT extends QaIntegrationSupport {
    @Autowired WithdrawalDataEraser eraser;
    @Autowired PlatformTransactionManager tm;

    private int count(String sql, Object... args) {
        return jdbc.queryForObject(sql, Integer.class, args);
    }

    @Test
    void eraseRemovesBlocksUnlinksSettingsAndReportDetail() {
        var me = member("탈퇴자");
        var other = member("남은사람");
        long a = me.getId(), b = other.getId();
        long low = Math.min(a, b), high = Math.max(a, b);
        jdbc.update("insert into member_block (blocker_id, blocked_id, created_at) values (?, ?, now(6))", a, b);
        jdbc.update("insert into member_block (blocker_id, blocked_id, created_at) values (?, ?, now(6))", b, a);
        jdbc.update("insert into friend_unlink (member_low_id, member_high_id, unlinked_by, created_at) values (?, ?, ?, now(6))", low, high, a);
        jdbc.update("insert into notification_setting (member_id, push_enabled, activity_enabled, meal_enabled, benefit_enabled, "
                + "news_enabled, quiet_enabled, quiet_start, quiet_end, created_at, updated_at) "
                + "values (?, 1, 1, 1, 1, 1, 0, '23:00', '07:00', now(6), now(6))", a);
        jdbc.update("insert into report (reporter_id, target_type, target_id, target_member_id, reason, detail, status, version, created_at, updated_at) "
                + "values (?, 'MEMBER', ?, ?, 'ETC', '전화번호를 물어봤어요', 'RECEIVED', 0, now(6), now(6))", a, b, b);
        jdbc.update("insert into report (reporter_id, target_type, target_id, target_member_id, reason, detail, status, version, created_at, updated_at) "
                + "values (?, 'MEMBER', ?, ?, 'ABUSE', '욕을 했어요', 'RECEIVED', 0, now(6), now(6))", b, a, a);

        new TransactionTemplate(tm).executeWithoutResult(s -> eraser.erase(a));

        assertEquals(0, count("select count(*) from member_block where blocker_id=?", a));
        // 남이 나를 한 차단은 남아 내 댓글을 계속 숨긴다
        assertEquals(1, count("select count(*) from member_block where blocker_id=? and blocked_id=?", b, a));
        assertEquals(0, count("select count(*) from friend_unlink where member_low_id=? and member_high_id=?", low, high));
        assertEquals(0, count("select count(*) from notification_setting where member_id=?", a));
        // 내가 한 신고: 행은 남고 내용만 지움
        assertEquals(1, count("select count(*) from report where reporter_id=? and detail is null", a));
        // 남이 나를 신고한 내용은 신고한 사람의 기록이라 그대로
        assertEquals(1, count("select count(*) from report where reporter_id=? and detail is not null", b));
    }
}
