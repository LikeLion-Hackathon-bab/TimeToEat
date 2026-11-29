package com.example.timetoeat.qa;

import org.junit.jupiter.api.Test;

import java.nio.file.Files;
import java.nio.file.Path;
import java.time.LocalDateTime;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

/** 알림 종류 열(notification.type)이 VARCHAR라 새 종류를 더해도 ALTER가 필요 없다(#327). */
class NotificationTypeColumnIT extends QaIntegrationSupport {

    private Map<String, Object> column() {
        return jdbc.queryForMap("select data_type, character_maximum_length len, is_nullable from information_schema.columns"
                + " where table_schema = database() and table_name = 'notification' and column_name = 'type'");
    }

    private void runMigration() throws Exception {
        String sql = Files.readString(Path.of("db/notification_type_varchar.sql"));
        for (String stmt : sql.replaceAll("(?m)^--.*$", "").split(";"))
            if (!stmt.isBlank()) jdbc.execute(stmt.trim());
    }

    /** Hibernate가 만든 열과 db/notification_type_varchar.sql 이 만든 열이 같은 모양이다(운영은 ddl-auto=validate). */
    @Test
    void entityColumnIsVarchar() {
        var col = column();
        assertEquals("varchar", col.get("data_type").toString().toLowerCase());
        assertEquals(32L, ((Number) col.get("len")).longValue());
        assertEquals("NO", col.get("is_nullable"));
    }

    /** 옛 ENUM 열에 있던 값은 바꾼 뒤에도 그대로 남고, 다시 실행해도 같다. */
    @Test
    void migrationKeepsOldValuesAndIsRepeatable() throws Exception {
        long receiver = member("type-col").getId();
        try {
            jdbc.execute("ALTER TABLE notification MODIFY COLUMN type ENUM('ANNOUNCEMENT_JOINED','AREA_NEWS','CHALLENGE_ACHIEVED',"
                    + "'COMMENT_CREATED','COMMERCIAL_NEWS','COUPON_ISSUED','DISCOUNT_NEWS','INVITATION_ACCEPTED','INVITATION_REJECTED',"
                    + "'INVITATION_SENT','MATCHING_COMPLETED','MEAL_NEWS','MEETING_CONFIRMED','MEETING_COORDINATING','MEETING_REMINDER',"
                    + "'POST_LIKED','POST_TAGGED','REFERRAL_ACTIVITY','REPLY_CREATED','SCHOOL_NEWS') NOT NULL");
            var now = LocalDateTime.now();
            jdbc.update("insert into notification (receiver_id, category, type, title, body, is_read, dedup_key, created_at, updated_at)"
                    + " values (?, 'ALARM', 'MEETING_REMINDER', 't', 'b', b'0', ?, ?, ?)", receiver, "type-col:" + receiver, now, now);

            runMigration();
            runMigration();

            assertEquals("varchar", column().get("data_type").toString().toLowerCase());
            assertEquals("MEETING_REMINDER", jdbc.queryForObject(
                    "select type from notification where dedup_key=?", String.class, "type-col:" + receiver));
        } finally {
            runMigration(); // 다른 시험이 쓰는 표를 VARCHAR로 되돌린다
            jdbc.update("delete from notification where receiver_id=?", receiver);
        }
    }
}
