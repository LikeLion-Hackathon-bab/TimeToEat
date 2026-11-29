package com.example.timetoeat.domain.member.export;

import org.junit.jupiter.api.Test;

import java.time.LocalDateTime;

import static org.assertj.core.api.Assertions.assertThat;

class DataExportRequestTest {
    private final LocalDateTime t0 = LocalDateTime.of(2026, 11, 29, 10, 0);

    @Test
    void readyUntilExpiresAtThenExpired() {
        var r = new DataExportRequest(1L, t0, t0.plus(DataExportService.VALID_FOR));
        r.refreshStatus(t0.plusHours(23).plusMinutes(59));
        assertThat(r.getStatus()).isEqualTo(DataExportStatus.READY);
        // 만료 시각 자체부터 만료
        r.refreshStatus(t0.plusHours(24));
        assertThat(r.getStatus()).isEqualTo(DataExportStatus.EXPIRED);
        assertThat(r.isExpired(t0)).isTrue(); // 한 번 만료되면 되돌아가지 않는다
    }

    @Test
    void downloadIsRecorded() {
        var r = new DataExportRequest(1L, t0, t0.plusHours(24));
        r.recordDownload(t0.plusMinutes(1));
        r.recordDownload(t0.plusMinutes(2));
        assertThat(r.getDownloadCount()).isEqualTo(2);
        assertThat(r.getLastDownloadedAt()).isEqualTo(t0.plusMinutes(2));
    }
}
