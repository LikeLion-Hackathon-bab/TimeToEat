package com.example.timetoeat.domain.participation.request;

import com.example.timetoeat.domain.post.application.port.dto.response.PostRes;
import com.example.timetoeat.global.common.ApiResponse;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import lombok.RequiredArgsConstructor;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.*;

import java.util.List;

/** 승인제 공고 신청 목록·승인·거절(E2E-12). 작성자만. */
@RestController
@RequestMapping("/api/v1/posts/{postId}/requests")
@RequiredArgsConstructor
@Tag(name = "공지 참가 신청 API")
public class JoinRequestController {
    private final JoinRequestService service;

    @GetMapping
    @Operation(summary = "대기 중 참가 신청 목록(작성자)")
    public ApiResponse<List<JoinRequestService.PendingRequest>> pending(
            @AuthenticationPrincipal(expression = "memberId") Long memberId, @PathVariable long postId) {
        return ApiResponse.success(service.pending(memberId, postId));
    }

    @PostMapping("/{requestId}/approve")
    @Operation(summary = "참가 신청 승인(작성자)")
    public ApiResponse<PostRes> approve(@AuthenticationPrincipal(expression = "memberId") Long memberId,
                                        @PathVariable long postId, @PathVariable long requestId) {
        return ApiResponse.success(service.approve(memberId, postId, requestId));
    }

    @PostMapping("/{requestId}/reject")
    @Operation(summary = "참가 신청 거절(작성자)")
    public ApiResponse<PostRes> reject(@AuthenticationPrincipal(expression = "memberId") Long memberId,
                                       @PathVariable long postId, @PathVariable long requestId) {
        return ApiResponse.success(service.reject(memberId, postId, requestId));
    }
}
