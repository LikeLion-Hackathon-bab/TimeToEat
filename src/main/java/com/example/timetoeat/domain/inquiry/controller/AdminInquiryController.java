package com.example.timetoeat.domain.inquiry.controller;

import com.example.timetoeat.domain.inquiry.dto.admin.AdminInquiryDetail;
import com.example.timetoeat.domain.inquiry.dto.admin.AdminInquiryItem;
import com.example.timetoeat.domain.inquiry.dto.admin.AnswerInquiryRequest;
import com.example.timetoeat.domain.inquiry.entity.InquiryStatus;
import com.example.timetoeat.domain.inquiry.service.AdminInquiryService;
import com.example.timetoeat.global.auth.LoginMemberId;
import com.example.timetoeat.global.common.ApiResponse;
import jakarta.validation.constraints.Positive;
import lombok.RequiredArgsConstructor;
import org.springframework.data.domain.Page;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.*;

/** 관리자 문의 API(#826). URL 규칙(SecurityConfig: /api/v1/admin/** hasRole ADMIN) + 서비스의 DB 역할 확인. */
@Validated
@RestController
@RequestMapping("/api/v1/admin/inquiries")
@RequiredArgsConstructor
@PreAuthorize("hasRole('ADMIN')")
public class AdminInquiryController {

    private final AdminInquiryService service;

    @GetMapping
    public ApiResponse<Page<AdminInquiryItem>> list(@LoginMemberId Long meId,
                                                    @RequestParam(required = false) InquiryStatus status,
                                                    @RequestParam(defaultValue = "0") int page,
                                                    @RequestParam(defaultValue = "20") int size) {
        return ApiResponse.success(service.list(meId, status, page, size));
    }

    @GetMapping("/{id}")
    public ApiResponse<AdminInquiryDetail> detail(@LoginMemberId Long meId, @PathVariable @Positive Long id) {
        return ApiResponse.success(service.detail(meId, id));
    }

    // 다시 보내면 답변 글만 고친다(알림은 처음 한 번)
    @PutMapping("/{id}/answer")
    public ApiResponse<AdminInquiryDetail> answer(@LoginMemberId Long meId, @PathVariable @Positive Long id,
                                                  @RequestBody AnswerInquiryRequest req) {
        return ApiResponse.success(service.answer(meId, id, req == null ? null : req.answer()), "답변을 저장했어요.");
    }
}
