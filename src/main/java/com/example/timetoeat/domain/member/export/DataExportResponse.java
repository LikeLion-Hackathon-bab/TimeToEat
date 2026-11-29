package com.example.timetoeat.domain.member.export;

import java.time.LocalDateTime;

public record DataExportResponse(Long id, DataExportStatus status, LocalDateTime requestedAt,
                                 LocalDateTime expiresAt, int downloadCount) {
    static DataExportResponse of(DataExportRequest r) {
        return new DataExportResponse(r.getId(), r.getStatus(), r.getRequestedAt(), r.getExpiresAt(), r.getDownloadCount());
    }
}
