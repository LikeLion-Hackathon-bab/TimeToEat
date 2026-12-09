package com.example.timetoeat.domain.notification.listener;

import com.example.timetoeat.domain.notification.service.NotificationRetentionService;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/**
 * 하루 한 번(기본 04:40 KST, 추천 기록 정리 10분 뒤) 오래된 알림을 지운다(#582).
 * 끄기: notification.retention.enabled=false (통합 시험은 purgeExpired() 를 직접 부른다).
 */
@Slf4j
@Component
@RequiredArgsConstructor
@ConditionalOnProperty(prefix = "notification.retention", name = "enabled", havingValue = "true", matchIfMissing = true)
public class NotificationRetentionScheduler {
    private final NotificationRetentionService retention;

    @Scheduled(cron = "${notification.retention.cron:0 40 4 * * *}", zone = "Asia/Seoul")
    public void run() {
        try {
            retention.purgeExpired();
        } catch (RuntimeException e) {
            log.warn("notification retention failed msg={}", e.getMessage());
        }
    }
}
