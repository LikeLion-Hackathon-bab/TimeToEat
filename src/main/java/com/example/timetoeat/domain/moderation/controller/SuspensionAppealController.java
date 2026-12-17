package com.example.timetoeat.domain.moderation.controller;

import com.example.timetoeat.domain.moderation.dto.SuspensionAppealRequest;
import com.example.timetoeat.domain.moderation.dto.SuspensionAppealView;
import com.example.timetoeat.domain.moderation.service.SuspensionAppealService;
import com.example.timetoeat.global.auth.jwt.JwtProvider;
import com.example.timetoeat.global.common.ApiResponse;
import com.example.timetoeat.global.error.GlobalErrorCode;
import com.example.timetoeat.global.error.exception.CustomException;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.util.StringUtils;
import org.springframework.web.bind.annotation.*;

/**
 * 정지된 회원의 이의 제기. access 토큰이 아니라 X-Appeal-Token(정지 회원이 refresh 할 때 받는 30분짜리 토큰)으로만 연다.
 * 그 토큰은 다른 API 에서 쓸 수 없고(access 검증이 typ 있는 토큰을 막음), 이 컨트롤러도 access 토큰을 받지 않는다.
 */
@RestController
@RequestMapping("/api/v1/suspension-appeal")
@RequiredArgsConstructor
public class SuspensionAppealController {
    static final String HEADER = "X-Appeal-Token";

    private final SuspensionAppealService service;
    private final JwtProvider jwtProvider;

    @GetMapping
    public ApiResponse<SuspensionAppealView> view(@RequestHeader(name = HEADER, required = false) String token) {
        return ApiResponse.success(service.view(memberOf(token)));
    }

    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    public ApiResponse<SuspensionAppealView> submit(@RequestHeader(name = HEADER, required = false) String token,
                                                    @RequestBody SuspensionAppealRequest req) {
        return ApiResponse.success(service.submit(memberOf(token), req == null ? null : req.reason()), "이의 제기를 보냈어요.");
    }

    private Long memberOf(String token) {
        if (!StringUtils.hasText(token)) throw new CustomException(GlobalErrorCode.UNAUTHORIZED);
        return jwtProvider.validateAppeal(token.strip());
    }
}
