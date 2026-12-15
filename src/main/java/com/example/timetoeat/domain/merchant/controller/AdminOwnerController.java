package com.example.timetoeat.domain.merchant.controller;

import com.example.timetoeat.domain.merchant.dto.OwnerDtos.*;
import com.example.timetoeat.domain.merchant.entity.OwnerApplicationStatus;
import com.example.timetoeat.domain.merchant.entity.OwnerNewsStatus;
import com.example.timetoeat.domain.merchant.service.AdminOwnerService;
import com.example.timetoeat.global.auth.LoginMemberId;
import com.example.timetoeat.global.common.ApiResponse;
import lombok.RequiredArgsConstructor;
import org.springframework.data.domain.Page;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.*;

/** 운영자: 사장님 신청·소식·가게(#805). URL 규칙(hasRole ADMIN) + 서비스의 DB 역할 확인. */
@RestController
@RequestMapping("/api/v1/admin")
@RequiredArgsConstructor
@PreAuthorize("hasRole('ADMIN')")
public class AdminOwnerController {
    private final AdminOwnerService service;

    @GetMapping("/owner-applications")
    public ApiResponse<Page<AdminApplicationItem>> applications(@LoginMemberId Long meId,
                                                                @RequestParam(required = false) OwnerApplicationStatus status,
                                                                @RequestParam(defaultValue = "0") int page,
                                                                @RequestParam(defaultValue = "20") int size) {
        return ApiResponse.success(service.applications(meId, status, page, size));
    }

    @PostMapping("/owner-applications/{applicationId}/decision")
    public ApiResponse<AdminApplicationItem> decide(@LoginMemberId Long meId, @PathVariable Long applicationId,
                                                    @RequestBody DecisionRequest req) {
        return ApiResponse.success(service.decide(meId, applicationId, req), "처리했습니다.");
    }

    /** 등록증 사진을 5분 동안 볼 수 있는 주소. 열 때마다 조치 기록에 남는다 */
    @GetMapping("/owner-applications/{applicationId}/certificate")
    public ApiResponse<CertificateView> certificate(@LoginMemberId Long meId, @PathVariable Long applicationId) {
        return ApiResponse.success(service.certificate(meId, applicationId));
    }

    @GetMapping("/owner-news")
    public ApiResponse<Page<AdminNewsItem>> news(@LoginMemberId Long meId,
                                                 @RequestParam(required = false) OwnerNewsStatus status,
                                                 @RequestParam(defaultValue = "0") int page,
                                                 @RequestParam(defaultValue = "20") int size) {
        return ApiResponse.success(service.news(meId, status, page, size));
    }

    @PostMapping("/owner-news/{newsId}/hide")
    public ApiResponse<AdminNewsItem> hide(@LoginMemberId Long meId, @PathVariable Long newsId, @RequestBody ReasonRequest req) {
        return ApiResponse.success(service.hideNews(meId, newsId, req), "내렸습니다.");
    }

    @PostMapping("/merchants/{merchantId}/suspend")
    public ApiResponse<MerchantView> suspend(@LoginMemberId Long meId, @PathVariable Long merchantId, @RequestBody ReasonRequest req) {
        return ApiResponse.success(service.suspendMerchant(meId, merchantId, req), "정지했습니다.");
    }

    @PostMapping("/merchants/{merchantId}/activate")
    public ApiResponse<MerchantView> activate(@LoginMemberId Long meId, @PathVariable Long merchantId, @RequestBody ReasonRequest req) {
        return ApiResponse.success(service.activateMerchant(meId, merchantId, req), "정지를 풀었습니다.");
    }
}
