package com.example.timetoeat.domain.member.controller;

import com.example.timetoeat.domain.member.dto.response.MemberStatisticsResponse;
import com.example.timetoeat.domain.member.service.MemberStatisticsQueryService;
import com.example.timetoeat.global.common.ApiResponse;
import lombok.RequiredArgsConstructor;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/v1/members")
@RequiredArgsConstructor
@PreAuthorize("isAuthenticated()")
public class MemberStatisticsQueryController {

    private final MemberStatisticsQueryService service;

    // 내 식사 통계. from/to 생략 = 오늘 포함 최근 30일(한국 날짜)
    @GetMapping("/me/statistics")
    public ApiResponse<MemberStatisticsResponse> getMyStatistics(
            @AuthenticationPrincipal(expression = "memberId") Long meId,
            @RequestParam(required = false) String from,
            @RequestParam(required = false) String to
    ) {
        return ApiResponse.success(service.getMyStatistics(meId, from, to));
    }
}
