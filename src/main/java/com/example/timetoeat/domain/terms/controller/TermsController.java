package com.example.timetoeat.domain.terms.controller;

import com.example.timetoeat.domain.terms.dto.request.AgreementRequest;
import com.example.timetoeat.domain.terms.dto.response.AgreementStatusResponse;
import com.example.timetoeat.domain.terms.dto.response.TermsResponse;
import com.example.timetoeat.domain.terms.service.AgreementCommandService;
import com.example.timetoeat.domain.terms.service.AgreementQueryService;
import com.example.timetoeat.domain.terms.service.TermsCatalog;
import com.example.timetoeat.global.common.ApiResponse;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.*;

import java.util.List;

@RestController
@RequestMapping("/api/v1")
@RequiredArgsConstructor
public class TermsController {

    private final TermsCatalog catalog;
    private final AgreementQueryService queryService;
    private final AgreementCommandService commandService;

    /** 지금 약관과 본문. 로그인 전에도 볼 수 있다(SecurityConfig). */
    @GetMapping("/terms")
    public ApiResponse<List<TermsResponse>> terms() {
        return ApiResponse.success(catalog.current());
    }

    @PreAuthorize("isAuthenticated()")
    @GetMapping("/members/me/agreements")
    public ApiResponse<AgreementStatusResponse> myAgreements(
            @AuthenticationPrincipal(expression = "memberId") Long meId) {
        return ApiResponse.success(queryService.status(meId));
    }

    @PreAuthorize("isAuthenticated()")
    @PostMapping("/members/me/agreements")
    public ApiResponse<AgreementStatusResponse> agree(
            @AuthenticationPrincipal(expression = "memberId") Long meId,
            @Valid @RequestBody AgreementRequest request) {
        return ApiResponse.success(commandService.record(meId, request));
    }
}
