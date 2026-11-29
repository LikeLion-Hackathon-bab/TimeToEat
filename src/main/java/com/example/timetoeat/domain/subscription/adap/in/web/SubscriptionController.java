package com.example.timetoeat.domain.subscription.adap.in.web;

import com.example.timetoeat.domain.subscription.application.port.in.usecase.SubscriptionUseCase;
import com.example.timetoeat.domain.post.domain.vo.member.MemberId;
import com.example.timetoeat.domain.post.domain.vo.post.PostId;
import com.example.timetoeat.global.common.ApiResponse;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import lombok.RequiredArgsConstructor;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/v1/subscribe/{postId}")
@RequiredArgsConstructor
@Tag(name = "공고 구독 API")
public class SubscriptionController {
    private final SubscriptionUseCase subscriptionUseCase;

    @PostMapping
    @Operation(summary = "공지 구독 API")
    public ApiResponse<Object> subscribe(
        @AuthenticationPrincipal(expression = "memberId") Long memberId,
        @PathVariable Long postId
    )
    {
        if (memberId == null) {
            throw new IllegalStateException("로그인이 필요한 서비스입니다.");
        }
        subscriptionUseCase.subscribe(new MemberId(memberId), new PostId(postId));

        return ApiResponse.success("공고 구독 완료.");
    }

    /** 빈자리 알림 끄기(E2E-12). 구독이 없어도 204. */
    @org.springframework.web.bind.annotation.DeleteMapping
    @org.springframework.web.bind.annotation.ResponseStatus(org.springframework.http.HttpStatus.NO_CONTENT)
    @Operation(summary = "공지 구독 취소 API")
    public void unsubscribe(
        @AuthenticationPrincipal(expression = "memberId") Long memberId,
        @PathVariable Long postId
    ) {
        if (memberId == null) {
            throw new IllegalStateException("로그인이 필요한 서비스입니다.");
        }
        subscriptionUseCase.unsubscribe(new MemberId(memberId), new PostId(postId));
    }
}
