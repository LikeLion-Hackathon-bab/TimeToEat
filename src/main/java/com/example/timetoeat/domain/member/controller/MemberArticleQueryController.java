package com.example.timetoeat.domain.member.controller;

import com.example.timetoeat.domain.article.dto.response.ArticleSummaryResponse;
import com.example.timetoeat.domain.article.service.ArticleQueryService;
import com.example.timetoeat.domain.member.service.MealPeriod;
import com.example.timetoeat.global.common.ApiResponse;
import com.example.timetoeat.global.error.GlobalErrorCode;
import com.example.timetoeat.global.error.exception.CustomException;
import jakarta.validation.constraints.Positive;
import lombok.RequiredArgsConstructor;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.domain.Sort;
import org.springframework.data.web.PageableDefault;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.*;

import java.time.Clock;
import java.time.LocalDate;
import java.time.ZoneId;

@Validated
@RestController
@RequestMapping("/api/v1/members")
@RequiredArgsConstructor
@PreAuthorize("isAuthenticated()")
public class MemberArticleQueryController {  // 확장성 + 도메인 경계 분리를 위해 엔드포인트 추가

    private static final ZoneId SEOUL = ZoneId.of("Asia/Seoul");

    private final ArticleQueryService articleQueryService;
    private final Clock clock;

    // 내 게시글 목록. type=written(기본, 내가 쓴 글)|tagged(내가 태그된 글), from/to 는 식사 날짜(생략 = 전체)
    @GetMapping("/me/articles")
    public ApiResponse<Page<ArticleSummaryResponse>> getMyArticles(
            @AuthenticationPrincipal(expression = "memberId") Long meId,
            @RequestParam(required = false) String type,
            @RequestParam(required = false) String from,
            @RequestParam(required = false) String to,
            @PageableDefault(size = 10, sort = "createdAt", direction = Sort.Direction.DESC)
            Pageable pageable
    ) {
        boolean tagged = isTagged(type);
        MealPeriod period = MealPeriod.parseOrNull(from, to, LocalDate.now(clock.withZone(SEOUL)));
        return ApiResponse.success(articleQueryService.getMyFeed(meId, tagged,
                period == null ? null : period.from(), period == null ? null : period.to(), pageable));
    }

    private static boolean isTagged(String type) {
        if (type == null || type.isBlank() || type.equalsIgnoreCase("written")) return false;
        if (type.equalsIgnoreCase("tagged")) return true;
        throw new CustomException(GlobalErrorCode.BAD_REQUEST);
    }

    // 특정 사용자 게시글 목록
    @GetMapping("/{memberId}/articles")
    public ApiResponse<Page<ArticleSummaryResponse>> getMemberArticles(
            @PathVariable @Positive Long memberId,
            @AuthenticationPrincipal(expression = "memberId") Long meId,
            @PageableDefault(size = 10, sort = "createdAt", direction = Sort.Direction.DESC)
            Pageable pageable
    ) {

        return ApiResponse.success(articleQueryService.getUserFeed(memberId, meId, pageable));
    }
}
