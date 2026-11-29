package com.example.timetoeat.domain.member.export;

/** 내려받기 요청 상태. 만료 시각이 지나면 EXPIRED 로 본다. */
public enum DataExportStatus {
    READY, EXPIRED
}
