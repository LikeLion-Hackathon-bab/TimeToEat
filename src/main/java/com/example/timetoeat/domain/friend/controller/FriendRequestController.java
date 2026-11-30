package com.example.timetoeat.domain.friend.controller;

import com.example.timetoeat.domain.friend.dto.request.FriendRequestCreateRequest;
import com.example.timetoeat.domain.friend.dto.response.*;
import com.example.timetoeat.domain.friend.service.FriendRequestService;
import com.example.timetoeat.domain.friend.service.MemberSearchService;
import com.example.timetoeat.global.common.ApiResponse;
import io.swagger.v3.oas.annotations.Operation;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.*;

import java.util.List;

/** 친구 요청·관계·추천(#352). 추천 코드로 맺는 방식(/referrals)은 그대로다. */
@RestController
@RequiredArgsConstructor
@PreAuthorize("isAuthenticated()")
public class FriendRequestController {

    private final FriendRequestService requestService;
    private final MemberSearchService searchService;

    @GetMapping("/api/v1/members/search")
    @Operation(summary = "닉네임으로 회원 검색 (2~20자, 최대 20명, 차단 관계 제외)")
    public ApiResponse<List<MemberCardResponse>> search(@AuthenticationPrincipal(expression = "memberId") Long meId,
                                                        @RequestParam(name = "q", required = false) String q) {
        return ApiResponse.success(searchService.search(meId, q));
    }

    @GetMapping("/api/v1/friends/suggestions")
    @Operation(summary = "함께 아는 친구로 친구 추천 (최대 10명)")
    public ApiResponse<List<MemberCardResponse>> suggestions(@AuthenticationPrincipal(expression = "memberId") Long meId) {
        return ApiResponse.success(searchService.suggestions(meId));
    }

    @GetMapping("/api/v1/friends/relation/{memberId}")
    @Operation(summary = "나와 한 회원의 관계 (NONE·FRIEND·SENT·RECEIVED)")
    public ApiResponse<FriendRelationResponse> relation(@AuthenticationPrincipal(expression = "memberId") Long meId,
                                                        @PathVariable Long memberId) {
        return ApiResponse.success(requestService.relation(meId, memberId));
    }

    @PostMapping("/api/v1/friends/requests")
    @Operation(summary = "친구 요청 보내기 (새로 만들면 201, 같은 요청이 대기 중이면 200)")
    public ResponseEntity<ApiResponse<FriendRequestSendResponse>> send(@AuthenticationPrincipal(expression = "memberId") Long meId,
                                                                      @RequestBody(required = false) FriendRequestCreateRequest body) {
        var res = requestService.send(meId, body == null ? null : body.receiverId());
        return ResponseEntity.status(res.created() ? HttpStatus.CREATED : HttpStatus.OK).body(ApiResponse.success(res));
    }

    @GetMapping("/api/v1/friends/requests")
    @Operation(summary = "친구 요청함 (box=received 기본, sent)")
    public ApiResponse<List<FriendRequestItemResponse>> box(@AuthenticationPrincipal(expression = "memberId") Long meId,
                                                            @RequestParam(name = "box", defaultValue = "received") String box) {
        return ApiResponse.success(requestService.box(meId, box));
    }

    @GetMapping("/api/v1/friends/requests/count")
    @Operation(summary = "받은 친구 요청 수")
    public ApiResponse<FriendRequestCountResponse> count(@AuthenticationPrincipal(expression = "memberId") Long meId) {
        return ApiResponse.success(requestService.count(meId));
    }

    @PostMapping("/api/v1/friends/requests/{requestId}/accept")
    @Operation(summary = "받은 친구 요청 수락")
    public ApiResponse<FriendRelationResponse> accept(@AuthenticationPrincipal(expression = "memberId") Long meId,
                                                      @PathVariable Long requestId) {
        return ApiResponse.success(requestService.accept(meId, requestId));
    }

    @PostMapping("/api/v1/friends/requests/{requestId}/decline")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    @Operation(summary = "받은 친구 요청 거절 (상대에게 알림 없음)")
    public void decline(@AuthenticationPrincipal(expression = "memberId") Long meId, @PathVariable Long requestId) {
        requestService.decline(meId, requestId);
    }

    @DeleteMapping("/api/v1/friends/requests/{requestId}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    @Operation(summary = "보낸 친구 요청 취소")
    public void cancel(@AuthenticationPrincipal(expression = "memberId") Long meId, @PathVariable Long requestId) {
        requestService.cancel(meId, requestId);
    }
}
