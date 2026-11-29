package com.example.timetoeat.domain.member.export;

import com.example.timetoeat.global.auth.util.CookieUtil;
import com.example.timetoeat.global.common.ApiResponse;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.servlet.http.Cookie;
import jakarta.servlet.http.HttpServletRequest;
import lombok.RequiredArgsConstructor;
import org.springframework.http.CacheControl;
import org.springframework.http.ContentDisposition;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.*;

@Tag(name = "내 정보 내려받기")
@RestController
@RequiredArgsConstructor
@RequestMapping("/api/v1/members/me/data-export")
public class DataExportController {
    private final DataExportService service;

    @Operation(summary = "다시 로그인이 필요한지와 최근 요청")
    @GetMapping
    public ApiResponse<DataExportOverviewResponse> overview(
            @AuthenticationPrincipal(expression = "memberId") Long memberId, HttpServletRequest request) {
        return ApiResponse.success(service.overview(memberId, refreshCookie(request)));
    }

    @Operation(summary = "내려받기 요청(최근 10분 안 로그인한 기기에서만, 하루 3번)")
    @PostMapping
    public ResponseEntity<ApiResponse<DataExportResponse>> request(
            @AuthenticationPrincipal(expression = "memberId") Long memberId, HttpServletRequest request) {
        return ResponseEntity.status(HttpStatus.ACCEPTED)
                .body(ApiResponse.success(service.request(memberId, refreshCookie(request))));
    }

    @Operation(summary = "요청 상태")
    @GetMapping("/{id}")
    public ApiResponse<DataExportResponse> get(@AuthenticationPrincipal(expression = "memberId") Long memberId,
                                               @PathVariable Long id) {
        return ApiResponse.success(service.get(memberId, id));
    }

    @Operation(summary = "파일 내려받기(JSON)")
    @GetMapping("/{id}/download")
    public ResponseEntity<byte[]> download(@AuthenticationPrincipal(expression = "memberId") Long memberId,
                                           @PathVariable Long id) {
        DataExportService.ExportFile file = service.download(memberId, id);
        return ResponseEntity.ok()
                .contentType(new MediaType(MediaType.APPLICATION_JSON, java.nio.charset.StandardCharsets.UTF_8))
                .header(HttpHeaders.CONTENT_DISPOSITION,
                        ContentDisposition.attachment().filename(file.filename()).build().toString())
                .cacheControl(CacheControl.noStore())
                .header(HttpHeaders.PRAGMA, "no-cache")
                .header("X-Content-Type-Options", "nosniff")
                .contentLength(file.body().length)
                .body(file.body());
    }

    private static String refreshCookie(HttpServletRequest request) {
        return CookieUtil.getCookie(request, CookieUtil.REFRESH_TOKEN_COOKIE_NAME).map(Cookie::getValue).orElse(null);
    }
}
