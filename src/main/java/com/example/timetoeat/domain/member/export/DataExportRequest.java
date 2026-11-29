package com.example.timetoeat.domain.member.export;

import com.example.timetoeat.global.util.BaseTimeEntity;
import jakarta.persistence.*;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;
import org.hibernate.annotations.ColumnDefault;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;

import java.time.LocalDateTime;

/**
 * 내 정보 내려받기 요청(db/data_export_request.sql). 파일 사본은 저장하지 않고 내려받을 때마다 DB에서 만든다.
 * 시각은 Asia/Seoul 벽시계.
 */
@Getter
@Entity
@NoArgsConstructor(access = AccessLevel.PROTECTED)
@Table(name = "data_export_request",
        indexes = @Index(name = "idx_data_export_request_member_created", columnList = "member_id, created_at"))
public class DataExportRequest extends BaseTimeEntity {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "member_id", nullable = false)
    private Long memberId;

    // ENUM 열은 값 추가 때마다 ALTER 가 필요해 VARCHAR 로 둔다
    @Enumerated(EnumType.STRING)
    @JdbcTypeCode(SqlTypes.VARCHAR)
    @Column(name = "status", nullable = false, length = 16)
    private DataExportStatus status;

    @Column(name = "requested_at", nullable = false)
    private LocalDateTime requestedAt;

    @Column(name = "expires_at", nullable = false)
    private LocalDateTime expiresAt;

    @Column(name = "last_downloaded_at")
    private LocalDateTime lastDownloadedAt;

    @ColumnDefault("0")
    @Column(name = "download_count", nullable = false)
    private int downloadCount;

    public DataExportRequest(Long memberId, LocalDateTime requestedAt, LocalDateTime expiresAt) {
        this.memberId = memberId;
        this.status = DataExportStatus.READY;
        this.requestedAt = requestedAt;
        this.expiresAt = expiresAt;
    }

    public boolean isExpired(LocalDateTime now) {
        return status == DataExportStatus.EXPIRED || !now.isBefore(expiresAt);
    }

    /** 만료 시각이 지났으면 상태를 EXPIRED 로 바꾼다. */
    public void refreshStatus(LocalDateTime now) {
        if (isExpired(now)) status = DataExportStatus.EXPIRED;
    }

    /** 내려받기 접근 기록 */
    public void recordDownload(LocalDateTime now) {
        downloadCount++;
        lastDownloadedAt = now;
    }
}
