package com.example.timetoeat.domain.member.export;

import com.fasterxml.jackson.annotation.JsonInclude;

/** latest 는 요청이 없으면 null 로 내려간다. */
public record DataExportOverviewResponse(boolean reauthRequired,
                                         @JsonInclude(JsonInclude.Include.ALWAYS) DataExportResponse latest) {}
