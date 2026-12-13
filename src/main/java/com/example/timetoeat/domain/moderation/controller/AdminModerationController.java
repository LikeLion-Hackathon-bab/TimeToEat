package com.example.timetoeat.domain.moderation.controller;

import com.example.timetoeat.domain.moderation.dto.*;
import com.example.timetoeat.domain.moderation.service.AdminModerationService;
import com.example.timetoeat.domain.report.entity.ReportStatus;
import com.example.timetoeat.domain.report.entity.ReportTargetType;
import com.example.timetoeat.global.common.ApiResponse;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.data.domain.Page;
import org.springframework.security.access.prepost.PreAuthorize;
import com.example.timetoeat.global.auth.LoginMemberId;
import org.springframework.web.bind.annotation.*;

/** 관리자 API. URL 규칙(SecurityConfig: /api/v1/admin/** hasRole ADMIN) + 서비스의 DB 역할 확인. */
@RestController
@RequestMapping("/api/v1/admin")
@RequiredArgsConstructor
@PreAuthorize("hasRole('ADMIN')")
public class AdminModerationController {
    private final AdminModerationService service;

    /** 관리자 확인용. 화면이 관리자 메뉴를 보일지 정할 때 부른다(관리자면 200, 아니면 403). */
    @GetMapping("/me")
    public ApiResponse<Long> me(@LoginMemberId Long meId) {
        service.requireAdmin(meId);
        return ApiResponse.success(meId);
    }

    @GetMapping("/reports")
    public ApiResponse<Page<AdminReportItem>> reports(@LoginMemberId Long meId,
                                                      @RequestParam(required = false) ReportStatus status,
                                                      @RequestParam(defaultValue = "0") int page,
                                                      @RequestParam(defaultValue = "20") int size) {
        return ApiResponse.success(service.listReports(meId, status, page, size));
    }

    @GetMapping("/reports/{reportId}")
    public ApiResponse<AdminReportDetail> report(@LoginMemberId Long meId,
                                                 @PathVariable Long reportId) {
        return ApiResponse.success(service.reportDetail(meId, reportId));
    }

    @PostMapping("/reports/{reportId}/resolve")
    public ApiResponse<AdminReportDetail> resolve(@LoginMemberId Long meId,
                                                  @PathVariable Long reportId,
                                                  @Valid @RequestBody ResolveReportRequest req) {
        return ApiResponse.success(service.resolve(meId, reportId, req), "처리했습니다.");
    }

    @PatchMapping("/members/{memberId}/status")
    public ApiResponse<AdminReportDetail.Member> memberStatus(@LoginMemberId Long meId,
                                                              @PathVariable Long memberId,
                                                              @Valid @RequestBody MemberStatusRequest req) {
        return ApiResponse.success(service.changeMemberStatus(meId, memberId, req));
    }

    @PatchMapping("/articles/{articleId}/status")
    public ApiResponse<AdminReportDetail.TargetPreview> articleStatus(@LoginMemberId Long meId,
                                                                      @PathVariable Long articleId,
                                                                      @Valid @RequestBody ContentStatusRequest req) {
        return ApiResponse.success(service.changeContent(meId, ReportTargetType.ARTICLE, articleId, req));
    }

    @PatchMapping("/comments/{commentId}/status")
    public ApiResponse<AdminReportDetail.TargetPreview> commentStatus(@LoginMemberId Long meId,
                                                                      @PathVariable Long commentId,
                                                                      @Valid @RequestBody ContentStatusRequest req) {
        return ApiResponse.success(service.changeContent(meId, ReportTargetType.COMMENT, commentId, req));
    }

    @GetMapping("/suspension-appeals")
    public ApiResponse<Page<AdminAppealItem>> appeals(@LoginMemberId Long meId,
                                                      @RequestParam(required = false) com.example.timetoeat.domain.moderation.entity.AppealStatus status,
                                                      @RequestParam(defaultValue = "0") int page,
                                                      @RequestParam(defaultValue = "20") int size) {
        return ApiResponse.success(service.listAppeals(meId, status, page, size));
    }

    @PostMapping("/suspension-appeals/{appealId}/decision")
    public ApiResponse<AdminAppealItem> decideAppeal(@LoginMemberId Long meId,
                                                     @PathVariable Long appealId,
                                                     @Valid @RequestBody AppealDecisionRequest req) {
        return ApiResponse.success(service.decideAppeal(meId, appealId, req), "처리했습니다.");
    }

    @GetMapping("/audit-logs")
    public ApiResponse<Page<AuditLogItem>> auditLogs(@LoginMemberId Long meId,
                                                     @RequestParam(defaultValue = "0") int page,
                                                     @RequestParam(defaultValue = "50") int size) {
        return ApiResponse.success(service.auditLogs(meId, page, size));
    }
}
