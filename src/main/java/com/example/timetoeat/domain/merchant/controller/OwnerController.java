package com.example.timetoeat.domain.merchant.controller;

import com.example.timetoeat.domain.merchant.dto.OwnerDtos.*;
import com.example.timetoeat.domain.merchant.service.OwnerApplicationService;
import com.example.timetoeat.domain.merchant.service.OwnerNewsService;
import com.example.timetoeat.global.auth.LoginMemberId;
import com.example.timetoeat.global.common.ApiResponse;
import lombok.RequiredArgsConstructor;
import org.springframework.data.domain.Page;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.*;

/** 사장님 웹 API(#805). 로그인한 회원이면 신청·내 상태를 볼 수 있고, 소식·가게 정보는 승인된 가게의 사장님만 쓴다. */
@RestController
@RequestMapping("/api/v1/owner")
@RequiredArgsConstructor
public class OwnerController {
    private final OwnerApplicationService applications;
    private final OwnerNewsService news;

    @PostMapping("/applications")
    @ResponseStatus(HttpStatus.CREATED)
    public ApiResponse<OwnerMe> apply(@LoginMemberId Long meId, @RequestBody ApplyRequest req) {
        return ApiResponse.success(applications.apply(meId, req), "신청했어요. 확인 뒤 알려 드릴게요.");
    }

    @GetMapping("/me")
    public ApiResponse<OwnerMe> me(@LoginMemberId Long meId) {
        return ApiResponse.success(applications.me(meId));
    }

    @PatchMapping("/merchant")
    public ApiResponse<MerchantView> merchant(@LoginMemberId Long meId, @RequestBody MerchantInfoRequest req) {
        return ApiResponse.success(applications.changeMerchant(meId, req));
    }

    @GetMapping("/news")
    public ApiResponse<Page<NewsView>> list(@LoginMemberId Long meId,
                                            @RequestParam(defaultValue = "0") int page,
                                            @RequestParam(defaultValue = "20") int size) {
        return ApiResponse.success(news.list(meId, page, size));
    }

    @GetMapping("/news/{newsId}")
    public ApiResponse<NewsView> get(@LoginMemberId Long meId, @PathVariable Long newsId) {
        return ApiResponse.success(news.get(meId, newsId));
    }

    @PostMapping("/news")
    @ResponseStatus(HttpStatus.CREATED)
    public ApiResponse<NewsView> create(@LoginMemberId Long meId, @RequestBody NewsRequest req) {
        return ApiResponse.success(news.create(meId, req));
    }

    @PatchMapping("/news/{newsId}")
    public ApiResponse<NewsView> update(@LoginMemberId Long meId, @PathVariable Long newsId, @RequestBody NewsRequest req) {
        return ApiResponse.success(news.update(meId, newsId, req));
    }

    @DeleteMapping("/news/{newsId}")
    public ApiResponse<Void> delete(@LoginMemberId Long meId, @PathVariable Long newsId, @RequestParam Long version) {
        news.delete(meId, newsId, version);
        return ApiResponse.successMessage("지웠어요.");
    }
}
