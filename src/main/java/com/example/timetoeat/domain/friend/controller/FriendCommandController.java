package com.example.timetoeat.domain.friend.controller;

import com.example.timetoeat.domain.friend.service.FriendUnlinkService;
import io.swagger.v3.oas.annotations.Operation;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/v1/friends")
@RequiredArgsConstructor
@PreAuthorize("isAuthenticated()")
public class FriendCommandController {

    private final FriendUnlinkService unlinkService;

    @DeleteMapping("/{memberId}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    @Operation(summary = "친구 끊기 API (상대에게 알림 없음, 다시 보내도 204)")
    public void removeFriend(
            @AuthenticationPrincipal(expression = "memberId") Long meId,
            @PathVariable Long memberId
    ) {
        unlinkService.removeFriend(meId, memberId);
    }
}
