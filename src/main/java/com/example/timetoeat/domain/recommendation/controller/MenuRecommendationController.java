package com.example.timetoeat.domain.recommendation.controller;

import com.example.timetoeat.domain.recommendation.dto.RecommendationDetailResponse;
import com.example.timetoeat.domain.recommendation.dto.RecommendationHistoryItem;
import com.example.timetoeat.domain.recommendation.dto.RecommendationResponse;
import com.example.timetoeat.domain.recommendation.dto.request.RecommendationFeedbackRequest;
import com.example.timetoeat.domain.recommendation.dto.request.RecommendationSelectionRequest;
import com.example.timetoeat.domain.recommendation.entity.FeedbackType;
import com.example.timetoeat.domain.recommendation.entity.RecentMode;
import com.example.timetoeat.domain.recommendation.service.RecommendationHistoryService;
import com.example.timetoeat.global.common.ApiResponse;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.data.domain.Page;
import org.springframework.security.access.prepost.PreAuthorize;
import com.example.timetoeat.global.auth.LoginMemberId;
import org.springframework.web.bind.annotation.*;

/**
 * 개인화 AI 메뉴 추천(SCR-24, AI-05)과 추천 기록(#356).
 * GET /api/v1/recommendations/me?topK=5&recentMode=EXCLUDE|PENALIZE&refresh=false
 */
@RestController
@RequestMapping("/api/v1/recommendations")
@RequiredArgsConstructor
@PreAuthorize("isAuthenticated()")
public class MenuRecommendationController {

    private final RecommendationHistoryService service;
    private final com.example.timetoeat.global.ratelimit.ActionLimiter actionLimiter;

    @GetMapping("/me")
    public ApiResponse<RecommendationResponse> me(
            @LoginMemberId Long meId,
            @RequestParam(defaultValue = "5") int topK,
            @RequestParam(defaultValue = "EXCLUDE") RecentMode recentMode,
            @RequestParam(defaultValue = "false") boolean refresh
    ) {
        // 다시 추천은 캐시를 건너뛰고 추천 서버를 부른다. 회원마다 1분 10번·24시간 100번까지(429 RECOMMENDATION_REFRESH_TOO_MANY)
        if (refresh) actionLimiter.check(com.example.timetoeat.global.ratelimit.ActionType.RECO_REFRESH, meId);
        return ApiResponse.success(service.recommend(meId, topK, recentMode, refresh));
    }

    @GetMapping("/me/history")
    public ApiResponse<Page<RecommendationHistoryItem>> history(
            @LoginMemberId Long meId,
            @RequestParam(defaultValue = "0") int page,
            @RequestParam(defaultValue = "20") int size
    ) {
        return ApiResponse.success(service.history(meId, page, size));
    }

    @GetMapping("/{id}")
    public ApiResponse<RecommendationDetailResponse> detail(
            @LoginMemberId Long meId, @PathVariable Long id) {
        return ApiResponse.success(service.detail(meId, id));
    }

    @PostMapping("/{id}/selection")
    public ApiResponse<RecommendationDetailResponse> select(
            @LoginMemberId Long meId, @PathVariable Long id,
            @Valid @RequestBody RecommendationSelectionRequest req) {
        return ApiResponse.success(service.select(meId, id, req.code()));
    }

    @PostMapping("/{id}/feedback")
    public ApiResponse<RecommendationDetailResponse> feedback(
            @LoginMemberId Long meId, @PathVariable Long id,
            @Valid @RequestBody RecommendationFeedbackRequest req) {
        return ApiResponse.success(service.addFeedback(meId, id, req.type(), req.code()));
    }

    @DeleteMapping("/{id}/feedback")
    public ApiResponse<RecommendationDetailResponse> undoFeedback(
            @LoginMemberId Long meId, @PathVariable Long id,
            @RequestParam FeedbackType type, @RequestParam(required = false) String code) {
        return ApiResponse.success(service.removeFeedback(meId, id, type, code));
    }
}
