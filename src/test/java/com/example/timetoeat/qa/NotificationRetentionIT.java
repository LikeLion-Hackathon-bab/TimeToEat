package com.example.timetoeat.qa;

import com.example.timetoeat.domain.notification.service.NotificationRetentionService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.redisson.api.RedissonClient;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.core.io.FileSystemResource;
import org.springframework.jdbc.datasource.init.ResourceDatabasePopulator;
import org.springframework.test.context.TestPropertySource;

import javax.sql.DataSource;
import java.time.Clock;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.*;

/** #582: 읽은 알림 90일, 안 읽은 알림 180일이 지나면 지운다. 전체 공개 소식은 그대로 둔다. */
@TestPropertySource(properties = {"notification.retention.enabled=false", "notification.retention.pause-ms=0"})
class NotificationRetentionIT extends QaIntegrationSupport {
    @Autowired NotificationRetentionService retention;
    @Autowired RedissonClient redisson;
    @Autowired Clock clock;
    @Autowired DataSource dataSource;

    @BeforeEach
    void clean() {
        jdbc.update("delete from notification");
    }

    private void insert(Long receiver, String category, boolean read, int daysAgo, String key) {
        LocalDateTime at = LocalDateTime.now(clock).minusDays(daysAgo);
        jdbc.update("insert into notification (receiver_id, category, type, title, body, is_read, dedup_key, created_at, updated_at) "
                        + "values (?, ?, ?, '제목', '본문', ?, ?, ?, ?)",
                receiver, category, "LOCAL_NEWS".equals(category) ? "AREA_NEWS" : "POST_LIKED", read, key, at, at);
    }

    private List<String> keys() {
        return jdbc.queryForList("select dedup_key from notification order by dedup_key", String.class);
    }

    @Test
    void keepsRecentAndUnreadWithinTheirPeriodAndDeletesTheRest() {
        insert(1L, "ALARM", true, 89, "read-89");
        insert(1L, "ALARM", true, 91, "read-91");
        insert(1L, "ALARM", false, 91, "unread-91");
        insert(1L, "ALARM", false, 179, "unread-179");
        insert(1L, "ALARM", false, 181, "unread-181");
        insert(null, "LOCAL_NEWS", false, 400, "news-400");

        assertEquals(2, retention.purgeExpired());
        assertEquals(List.of("news-400", "read-89", "unread-179", "unread-91"), keys());
        assertEquals(0, retention.purgeExpired(), "두 번 돌려도 같다");
    }

    @Test
    void deletesInSmallChunksUntilDone() {
        List<Object[]> rows = new ArrayList<>();
        LocalDateTime old = LocalDateTime.now(clock).minusDays(200);
        for (int i = 0; i < 1_201; i++) rows.add(new Object[]{(long) (i % 7), "k" + i, old, old});
        jdbc.batchUpdate("insert into notification (receiver_id, category, type, title, body, is_read, dedup_key, created_at, updated_at) "
                + "values (?, 'ALARM', 'POST_LIKED', '제목', '본문', false, ?, ?, ?)", rows);
        insert(1L, "ALARM", false, 1, "fresh");

        assertEquals(1_201, retention.purgeExpired());
        assertEquals(List.of("fresh"), keys());
    }

    @Test
    void skipsWhileAnotherServerIsSweeping() throws Exception {
        insert(1L, "ALARM", true, 100, "read-100");
        var lock = redisson.getLock("NOTIFICATION_RETENTION_SWEEP");
        // 다른 서버가 잡은 것처럼 다른 스레드에서 잡는다
        CompletableFuture.runAsync(() -> lock.lock(30, TimeUnit.SECONDS)).get(5, TimeUnit.SECONDS);
        try {
            assertEquals(-1, retention.purgeExpired());
            assertEquals(List.of("read-100"), keys());
        } finally {
            lock.forceUnlock();
        }
        assertEquals(1, retention.purgeExpired());
    }

    @Test
    void sqlFileCreatesTheSameIndexAsTheEntity() {
        assertEquals(INDEX_COLUMNS, retentionIndexColumns(), "엔티티가 만든 인덱스");
        jdbc.execute("drop index idx_notification_retention on notification");
        new ResourceDatabasePopulator(new FileSystemResource("db/notification_retention_index.sql")).execute(dataSource);
        assertEquals(INDEX_COLUMNS, retentionIndexColumns(), "SQL 파일이 만든 인덱스");
    }

    /** 읽은 알림만 지울 때도 남길 안 읽은 알림을 훑지 않는다: 색인 앞 두 열이 상수라 범위가 지울 행뿐이다. */
    @Test
    void readPurgeUsesTheRetentionIndex() {
        var plan = jdbc.queryForMap("explain delete from notification where category = 'ALARM' and is_read = 1 "
                + "and created_at < ? order by created_at limit 500", LocalDateTime.now(clock));
        assertEquals("idx_notification_retention", plan.get("key"));
    }

    private static final List<String> INDEX_COLUMNS = List.of("category", "is_read", "created_at");

    private List<String> retentionIndexColumns() {
        return jdbc.queryForList("select column_name from information_schema.statistics "
                + "where table_schema = database() and table_name = 'notification' and index_name = 'idx_notification_retention' "
                + "order by seq_in_index", String.class);
    }
}
