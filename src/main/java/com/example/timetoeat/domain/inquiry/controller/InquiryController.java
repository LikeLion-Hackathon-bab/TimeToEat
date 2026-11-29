package com.example.timetoeat.domain.inquiry.controller;

import com.example.timetoeat.domain.inquiry.dto.request.CreateInquiryRequest;
import com.example.timetoeat.domain.inquiry.dto.response.InquiryCreatedResponse;
import com.example.timetoeat.domain.inquiry.dto.response.InquiryDetailResponse;
import com.example.timetoeat.domain.inquiry.dto.response.InquirySummaryResponse;
import com.example.timetoeat.domain.inquiry.service.InquiryService;
import com.example.timetoeat.global.common.ApiResponse;
import jakarta.validation.constraints.Positive;
import lombok.RequiredArgsConstructor;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.web.PageableDefault;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.*;

@Validated
@RestController
@RequestMapping("/api/v1/inquiries")
@RequiredArgsConstructor
@PreAuthorize("isAuthenticated()")
public class InquiryController {

    private final InquiryService service;

    // 문의 보내기. 같은 Idempotency-Key 를 다시 보내면 200 + 처음 만든 문의
    @PostMapping
    public ResponseEntity<ApiResponse<InquiryCreatedResponse>> create(
            @AuthenticationPrincipal(expression = "memberId") Long meId,
            @RequestHeader(value = "Idempotency-Key", required = false) String idempotencyKey,
            @RequestBody CreateInquiryRequest request
    ) {
        var result = service.create(meId, idempotencyKey, request);
        return ResponseEntity.status(result.created() ? HttpStatus.CREATED : HttpStatus.OK)
                .body(ApiResponse.success(result.body()));
    }

    // 내 문의 내역(최신순)
    @GetMapping("/me")
    public ApiResponse<Page<InquirySummaryResponse>> getMine(
            @AuthenticationPrincipal(expression = "memberId") Long meId,
            @PageableDefault(size = 20) Pageable pageable
    ) {
        return ApiResponse.success(service.getMine(meId, pageable));
    }

    // 문의 상세(본인 것만)
    @GetMapping("/{id}")
    public ApiResponse<InquiryDetailResponse> getDetail(
            @AuthenticationPrincipal(expression = "memberId") Long meId,
            @PathVariable @Positive Long id
    ) {
        return ApiResponse.success(service.getDetail(meId, id));
    }
}
