package com.example.timetoeat.domain.push.controller;

import com.example.timetoeat.domain.push.dto.PushTokenRequest;
import com.example.timetoeat.domain.push.service.PushTokenService;
import com.example.timetoeat.global.auth.LoginMemberId;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.*;

/**
 * 기획 문서 §15.3 POST /api/push/subscribe 를 FCM 토큰 방식·인증 사용자 기준으로 바꾼 것.
 * userId 는 본문이 아니라 JWT 에서 가져온다. 임의 발송 API(/api/push/send)는 두지 않는다
 * (§15.3 "발송 API에 서버 또는 관리자 권한" — 발송은 알림 생성 시 서버 내부에서만).
 */
@RestController
@RequestMapping("/api/v1/push/tokens")
@RequiredArgsConstructor
@PreAuthorize("isAuthenticated()")
public class PushTokenController {

    private final PushTokenService pushTokens;

    @PostMapping
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void register(@LoginMemberId Long meId,
                         @Valid @RequestBody PushTokenRequest req) {
        pushTokens.register(meId, req.token(), req.platform());
    }

    @DeleteMapping
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void unregister(@LoginMemberId Long meId,
                           @Valid @RequestBody PushTokenRequest req) {
        pushTokens.unregister(meId, req.token());
    }
}
