package com.example.timetoeat.domain.report.controller;

import com.example.timetoeat.domain.report.dto.CreateReportRequest;
import com.example.timetoeat.domain.report.dto.ReportResponse;
import com.example.timetoeat.domain.report.service.ReportService;
import com.example.timetoeat.global.common.ApiResponse;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.*;

import java.util.List;

@RestController
@RequestMapping("/api/v1/reports")
@RequiredArgsConstructor
@PreAuthorize("isAuthenticated()")
public class ReportController {
    private final ReportService reportService;

    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    public ApiResponse<ReportResponse> create(@AuthenticationPrincipal(expression = "memberId") Long meId,
                                              @Valid @RequestBody CreateReportRequest req) {
        return ApiResponse.success(reportService.create(meId, req), "신고를 접수했습니다.");
    }

    @GetMapping("/me")
    public ApiResponse<List<ReportResponse>> mine(@AuthenticationPrincipal(expression = "memberId") Long meId) {
        return ApiResponse.success(reportService.mine(meId));
    }
}
