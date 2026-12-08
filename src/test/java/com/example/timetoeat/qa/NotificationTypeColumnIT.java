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
        return column("notification");
    }

    private Map<String, Object> column(String table) {
        return jdbc.queryForMap("select data_type, character_maximum_length len, is_nullable from information_schema.columns"
                + " where table_schema = database() and table_name = ? and column_name = 'type'", table);
    }

    /** db/notification_type_varchar.sql 문장을 table 에 돌린다(파일의 표 이름 notification 만 바꾼다) */
    private void runMigration(String table) throws Exception {
        String sql = Files.readString(Path.of("db/notification_type_varchar.sql"));
        for (String stmt : sql.replaceAll("(?m)^--.*$", "").split(";")) {
            if (stmt.isBlank()) continue;
            String s = stmt.trim();
            assertTrue(s.startsWith("ALTER TABLE notification "), "복사 표로 돌릴 수 없는 문장: " + s);
            jdbc.execute(s.replace("ALTER TABLE notification ", "ALTER TABLE " + table + " "));
        }
    }

    /** Hibernate가 만든 열과 db/notification_type_varchar.sql 이 만든 열이 같은 모양이다(운영은 ddl-auto=validate). */
    @Test
    void entityColumnIsVarchar() {
        var col = column();
        assertEquals("varchar", col.get("data_type").toString().toLowerCase());
        assertEquals(32L, ((Number) col.get("len")).longValue());
        assertEquals("NO", col.get("is_nullable"));
    }

    /**
     * 옛 ENUM 열에 있던 값은 바꾼 뒤에도 그대로 남고, 다시 실행해도 같다.
     * 같은 컨텍스트를 쓰는 다른 시험이 notification 에 새 종류(ENUM 목록에 없는 값) 행을 남겼을 수 있어,
     * 공용 표를 옛 ENUM 으로 되돌리면 "Data truncated" 로 실패한다. 그래서 같은 모양의 복사 표에서 마이그레이션 문장을 돌린다.
     */
    @Test
    void migrationKeepsOldValuesAndIsRepeatable() throws Exception {
        String copy = "qa_notification_type_col";
        jdbc.execute("DROP TABLE IF EXISTS " + copy);
        jdbc.execute("CREATE TABLE " + copy + " LIKE notification");
        try {
            jdbc.execute("ALTER TABLE " + copy + " MODIFY COLUMN type ENUM('ANNOUNCEMENT_JOINED','AREA_NEWS','CHALLENGE_ACHIEVED',"
                    + "'COMMENT_CREATED','COMMERCIAL_NEWS','COUPON_ISSUED','DISCOUNT_NEWS','INVITATION_ACCEPTED','INVITATION_REJECTED',"
                    + "'INVITATION_SENT','MATCHING_COMPLETED','MEAL_NEWS','MEETING_CONFIRMED','MEETING_COORDINATING','MEETING_REMINDER',"
                    + "'POST_LIKED','POST_TAGGED','REFERRAL_ACTIVITY','REPLY_CREATED','SCHOOL_NEWS') NOT NULL");
            var now = LocalDateTime.now();
            jdbc.update("insert into " + copy + " (receiver_id, category, type, title, body, is_read, dedup_key, created_at, updated_at)"
                    + " values (?, 'ALARM', 'MEETING_REMINDER', 't', 'b', b'0', ?, ?, ?)", 1L, "type-col:1", now, now);

            runMigration(copy);
            runMigration(copy);

            assertEquals("varchar", column(copy).get("data_type").toString().toLowerCase());
            assertEquals(32L, ((Number) column(copy).get("len")).longValue());
            assertEquals("MEETING_REMINDER", jdbc.queryForObject(
                    "select type from " + copy + " where dedup_key=?", String.class, "type-col:1"));
        } finally {
            jdbc.execute("DROP TABLE IF EXISTS " + copy);
        }
    }
}
