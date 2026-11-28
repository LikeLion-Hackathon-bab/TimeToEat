package com.example.timetoeat.qa;

import com.example.timetoeat.domain.invitation.adap.out.persistence.InvitationAdap;
import com.example.timetoeat.domain.invitation.domain.Invitation;
import com.example.timetoeat.domain.post.domain.vo.member.MemberId;
import com.example.timetoeat.global.error.exception.CustomException;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.core.io.FileSystemResource;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.datasource.init.ResourceDatabasePopulator;

import javax.sql.DataSource;
import java.time.LocalDateTime;

import static org.junit.jupiter.api.Assertions.*;

/**
 * 참여(공고, 회원)와 PENDING 초대(보낸이, 받는이) 유일 제약. 앱 잠금이 1차 방어이고 이 제약은 마지막 방어다.
 * db/*.sql 은 기존 중복을 정리한 뒤 제약을 만들고, 여러 번 실행해도 된다. 제약에 걸리면 500 대신 409.
 */
class UniqueGuardsIT extends QaIntegrationSupport {
    @Autowired DataSource dataSource;
    @Autowired InvitationAdap invitationAdap;

    private void apply(String file) {
        new ResourceDatabasePopulator(new FileSystemResource("db/" + file)).execute(dataSource);
    }

    private boolean hasIndex(String table, String name) {
        return jdbc.queryForObject("select count(*) from information_schema.statistics where table_schema = database() "
                + "and table_name = ? and index_name = ?", Integer.class, table, name) > 0;
    }

    private void invite(long from, long to, String status) {
        jdbc.update("insert into invitation (inviter_id, invitee_id, message, status, created_at) values (?, ?, '밥', ?, ?)",
                from, to, status, LocalDateTime.now());
    }

    @AfterEach
    void restore() {
        // 다른 시험이 쓰는 스키마를 원래대로(참여 제약 있음) 둔다
        if (!hasIndex("participation", "uk_participation_post_member")) apply("participation_unique.sql");
    }

    @Test
    void participationMigrationRemovesDuplicatesThenAddsConstraintAndIsRepeatable() {
        var owner = member("공고주");
        var joiner = member("참여자");
        var post = openPost(owner, 4);
        // 제약 없는 기존 DB 를 흉내 낸다. 외래키가 유일 인덱스를 쓰고 있어서 post_id 인덱스를 먼저 만든다.
        if (!hasIndex("participation", "ix_participation_post_tmp"))
            jdbc.execute("create index ix_participation_post_tmp on participation (post_id)");
        jdbc.execute("alter table participation drop index uk_participation_post_member");
        jdbc.update("insert into participation (post_id, member_id) values (?, ?)", post.getId(), joiner.getId());
        jdbc.update("insert into participation (post_id, member_id) values (?, ?)", post.getId(), joiner.getId());
        Long firstId = jdbc.queryForObject("select min(id) from participation where post_id=?", Long.class, post.getId());

        apply("participation_unique.sql");
        apply("participation_unique.sql"); // 두 번째는 아무 일도 없다

        assertTrue(hasIndex("participation", "uk_participation_post_member"));
        assertEquals(1, participationRows(post.getId()));
        assertEquals(firstId, jdbc.queryForObject("select id from participation where post_id=?", Long.class, post.getId()),
                "먼저 들어온 행을 남긴다");
        assertThrows(DataIntegrityViolationException.class, () ->
                jdbc.update("insert into participation (post_id, member_id) values (?, ?)", post.getId(), joiner.getId()));
        jdbc.execute("drop index ix_participation_post_tmp on participation");
    }

    @Test
    void invitationMigrationKeepsNewestPendingAndBlocksOnlyPendingPairs() {
        var a = member("김민준");
        var b = member("최서연");
        if (hasIndex("invitation", "uk_invitation_pending_pair"))
            jdbc.execute("alter table invitation drop index uk_invitation_pending_pair");
        invite(a.getId(), b.getId(), "PENDING");
        invite(a.getId(), b.getId(), "PENDING");
        Long newest = jdbc.queryForObject("select max(id) from invitation where inviter_id=?", Long.class, a.getId());

        apply("invitation_pending_unique.sql");
        apply("invitation_pending_unique.sql");

        assertTrue(hasIndex("invitation", "uk_invitation_pending_pair"));
        assertEquals(newest, jdbc.queryForObject(
                "select id from invitation where inviter_id=? and invitee_id=? and status='PENDING'", Long.class, a.getId(), b.getId()));
        assertEquals(1, jdbc.queryForObject("select count(*) from invitation where inviter_id=? and status='CANCELLED'",
                Integer.class, a.getId()));

        // PENDING 이 아닌 초대는 몇 건이든 된다. 반대 방향 PENDING 도 된다.
        invite(a.getId(), b.getId(), "REJECTED");
        invite(a.getId(), b.getId(), "REJECTED");
        invite(b.getId(), a.getId(), "PENDING");
        // 같은 방향 PENDING 은 DB 가 막는다
        assertThrows(DataIntegrityViolationException.class, () -> invite(a.getId(), b.getId(), "PENDING"));

        // 앱 확인을 건너뛴 저장도 500 이 아니라 409
        var e = assertThrows(CustomException.class, () ->
                invitationAdap.save(Invitation.withoutId(new MemberId(a.getId()), new MemberId(b.getId()), "밥")));
        assertEquals(409, e.getBaseError().getHttpStatus().value());
    }
}
