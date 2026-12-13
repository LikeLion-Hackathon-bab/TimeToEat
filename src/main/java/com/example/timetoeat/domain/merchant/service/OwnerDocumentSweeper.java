package com.example.timetoeat.domain.merchant.service;

import com.example.timetoeat.domain.merchant.repository.OwnerApplicationRepository;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

import java.time.Clock;
import java.time.LocalDateTime;

/**
 * 사업자등록증 사진 정리(#805). 승인·반려 뒤 30일이 지나면 신청에 남은 사진 주소를 지운다.
 * 저장소(S3)의 사진 파일 자체는 Socket 서버에 한 장 지우기 API 가 생기면 함께 지운다(지금은 주소만 끊는다).
 */
@Slf4j
@Component
public class OwnerDocumentSweeper {
    public static final int KEEP_DAYS = 30;

    private final OwnerApplicationRepository applications;
    private final Clock clock;
    private final boolean enabled;

    public OwnerDocumentSweeper(OwnerApplicationRepository applications, Clock clock,
                                @Value("${app.owner.document-sweep-enabled:true}") boolean enabled) {
        this.applications = applications;
        this.clock = clock;
        this.enabled = enabled;
    }

    @Scheduled(initialDelayString = "${app.owner.document-sweep-initial-ms:900000}",
            fixedDelayString = "${app.owner.document-sweep-delay-ms:21600000}")
    public void run() {
        if (!enabled) return;
        try {
            purge();
        } catch (RuntimeException e) {
            log.warn("owner document sweep failed msg={}", e.getMessage());
        }
    }

    /** 지운 사진 주소 수. 시험은 이것을 직접 부른다 */
    @Transactional
    public int purge() {
        LocalDateTime now = LocalDateTime.now(clock);
        int n = applications.purgeCertificates(now.minusDays(KEEP_DAYS), now);
        if (n > 0) log.info("owner certificate photos purged rows={}", n);
        return n;
    }
}
