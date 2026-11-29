package com.example.timetoeat.domain.member.service;

import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.MediaType;
import org.springframework.http.client.SimpleClientHttpRequestFactory;
import org.springframework.stereotype.Component;
import org.springframework.util.LinkedMultiValueMap;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientResponseException;

/**
 * 카카오 연결 끊기(POST /v1/user/unlink, 앱 어드민 키). 카카오 로그인 정책상 서비스 탈퇴 때 부른다.
 * 어드민 키(KAKAO_ADMIN_KEY)가 없으면 부르지 않는다. 그때 회원은 카카오 계정 설정의 '연결된 서비스'에서 직접 끊을 수 있다.
 */
@Slf4j
@Component
public class KakaoUnlinkClient {
    /** BAD_KEY: 어드민 키가 틀림(401). 키를 고칠 때까지 기다린다. */
    public enum Result { UNLINKED, ALREADY_GONE, SKIPPED, BAD_KEY, FAILED }

    private final String adminKey;
    private final RestClient http;

    public KakaoUnlinkClient(@Value("${kakao.admin-key:${KAKAO_ADMIN_KEY:}}") String adminKey,
                             @Value("${kakao.api-base:https://kapi.kakao.com}") String apiBase) {
        this.adminKey = adminKey == null ? "" : adminKey.trim();
        var factory = new SimpleClientHttpRequestFactory();
        factory.setConnectTimeout(3000);
        factory.setReadTimeout(5000);
        this.http = RestClient.builder().baseUrl(apiBase).requestFactory(factory).build();
    }

    public boolean configured() { return !adminKey.isEmpty(); }

    public Result unlink(String kakaoUserId) {
        if (kakaoUserId == null || kakaoUserId.isBlank()) return Result.SKIPPED;
        if (!configured()) return Result.SKIPPED;
        var form = new LinkedMultiValueMap<String, String>();
        form.add("target_id_type", "user_id");
        form.add("target_id", kakaoUserId);
        try {
            http.post().uri("/v1/user/unlink")
                    .header("Authorization", "KakaoAK " + adminKey)
                    .contentType(MediaType.APPLICATION_FORM_URLENCODED)
                    .body(form)
                    .retrieve().toBodilessEntity();
            return Result.UNLINKED;
        } catch (RestClientResponseException e) {
            // 이미 끊긴 사용자는 400 + code -101 로 온다. 다시 해도 같으므로 끝난 것으로 본다.
            // 다른 400(-2 파라미터 오류 등)과 401(어드민 키 오류)은 실패로 두고 다시 시도한다.
            int status = e.getStatusCode().value();
            if (status == 400 && e.getResponseBodyAsString().matches("(?s).*\"code\"\\s*:\\s*-101\\b.*")) return Result.ALREADY_GONE;
            if (status == 401) {
                log.warn("카카오 연결 끊기 실패: 어드민 키를 확인하세요 status=401");
                return Result.BAD_KEY;
            }
            log.warn("카카오 연결 끊기 실패 status={}", status);
            return Result.FAILED;
        } catch (RuntimeException e) {
            log.warn("카카오 연결 끊기 실패 {}", e.getClass().getSimpleName());
            return Result.FAILED;
        }
    }
}
