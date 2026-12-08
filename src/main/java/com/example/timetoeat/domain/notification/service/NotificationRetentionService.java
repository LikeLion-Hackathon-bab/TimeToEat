package com.example.timetoeat.domain.notification.service;

import lombok.extern.slf4j.Slf4j;
import org.redisson.api.RLock;
import org.redisson.api.RedissonClient;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;

import java.time.Clock;
import java.time.Duration;
import java.time.LocalDateTime;
import java.util.concurrent.TimeUnit;

/**
 * 오래된 알림을 지운다(#582). 회원이 지우지 않으면 notification 표가 끝없이 커졌다.
 * - 읽은 알림: 만든 지 {@link #READ_RETENTION} 지나면 지운다.
 * - 안 읽은 알림: {@link #UNREAD_RETENTION} 지나면 지운다(오래 안 본 알림도 무한히 두지 않는다).
 * - 전체 공개 소식(LOCAL_NEWS)은 운영자가 관리하므로 건드리지 않는다.
 *
 * 한 문장에 {@link #CHUNK}행씩, 문장마다 바로 커밋한다(긴 잠금·큰 undo 로그를 피한다). 한 번에 {@link #maxBatches}묶음까지만 하고
 * 남으면 다음 날 이어서 한다. (category, is_read, created_at) 색인(db/notification_retention_index.sql)으로
 * 읽음 여부마다 오래된 쪽부터 지울 행만 훑는다(남길 안 읽은 알림을 다시 훑거나 잠그지 않는다).
 * 서버가 겹쳐 돌아도(배포 중) Redisson 잠금을 기다리지 않고 잡은 쪽만 돈다(PostExpirySweeper 와 같은 방식).
 *
 * 지운 알림의 dedup_key 도 사라진다. 키에 사건 id·회차·날짜가 들어 있어 90일 뒤 같은 사건이 다시 오지 않는다.
 * 좋아요를 90일 넘게 지나 껐다 켜면 알림이 한 번 더 갈 수 있다. 그 정도는 받아들인다.
 */
@Slf4j
@Service
public class NotificationRetentionService {
    public static final Duration READ_RETENTION = Duration.ofDays(90);
    public static final Duration UNREAD_RETENTION = Duration.ofDays(180);
    static final String SWEEP_LOCK = "NOTIFICATION_RETENTION_SWEEP";
    static final int CHUNK = 500;

    private final JdbcTemplate jdbc;
    private final RedissonClient redisson;
    private final Clock clock;
    private final int maxBatches;
    private final long pauseMs;

    public NotificationRetentionService(JdbcTemplate jdbc, RedissonClient redisson, Clock clock,
                                        @Value("${notification.retention.max-batches:200}") int maxBatches,
                                        @Value("${notification.retention.pause-ms:50}") long pauseMs) {
        this.jdbc = jdbc;
        this.redisson = redisson;
        this.clock = clock;
        this.maxBatches = maxBatches;
        this.pauseMs = pauseMs;
    }

    /** @return 지운 행 수. 다른 서버가 도는 중이면 -1. */
    public int purgeExpired() {
        RLock lock = redisson.getLock(SWEEP_LOCK);
        boolean locked;
        try {
            locked = lock.tryLock(0, TimeUnit.SECONDS); // 기다리지 않는다. 임대 시간은 watchdog 이 연장한다
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return -1;
        }
        if (!locked) return -1;
        try {
            LocalDateTime now = LocalDateTime.now(clock);
            int[] budget = {maxBatches};
            int unread = purge(false, now.minus(UNREAD_RETENTION), budget);
            int read = purge(true, now.minus(READ_RETENTION), budget);
            if (unread + read > 0)
                log.info("notification purged read={} unread={} batchesLeft={}", read, unread, budget[0]);
            return unread + read;
        } finally {
            if (lock.isHeldByCurrentThread()) lock.unlock();
        }
    }

    /** 읽음 여부가 read 이고 cutoff 보다 오래된 알림. 색인 앞 두 열이 같은 값이라 created_at 순서로 지울 행만 훑는다. */
    private int purge(boolean read, LocalDateTime cutoff, int[] budget) {
        int total = 0;
        while (budget[0] > 0) {
            budget[0]--;
            int n = jdbc.update("delete from notification where category = 'ALARM' and is_read = ? and created_at < ?"
                    + " order by created_at limit " + CHUNK, read, cutoff);
            total += n;
            if (n < CHUNK || !pause()) break;
        }
        return total;
    }

    /** @return 종료 중(인터럽트)이면 false. 남은 행은 다음 날 지운다. */
    private boolean pause() {
        if (pauseMs <= 0) return !Thread.currentThread().isInterrupted();
        try {
            Thread.sleep(pauseMs); // 복제·다른 쓰기에 숨 돌릴 틈을 준다
            return true;
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return false;
        }
    }
}
