package com.example.timetoeat.domain.member.service;

import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;
import org.springframework.web.reactive.function.client.WebClient;

import java.time.Duration;

/**
 * 탈퇴 회원이 올린 사진 원본 삭제를 Socket 에 맡긴다(S3 자격증명은 Socket 에만 있다, #457).
 * Socket: DELETE /api/members/{회원번호}/uploads, X-Room-Key 필요. 여러 번 불러도 결과가 같다.
 */
@Slf4j
@Component
public class WithdrawnPhotoClient {
    private static final Duration WAIT = Duration.ofSeconds(20);

    private final WebClient webClient;
    private final String socketBaseUrl;
    private final String roomKey;

    /** Spring → Socket 방향 키(SPRING_TO_SOCKET_KEY), 없으면 예전 ROOM_RESULT_KEY(RX-6). */
    @org.springframework.beans.factory.annotation.Autowired
    public WithdrawnPhotoClient(WebClient webClient, @Value("${matching.socket-base-url}") String socketBaseUrl,
                                @Value("${SPRING_TO_SOCKET_KEY:}") String roomKey, @Value("${ROOM_RESULT_KEY:}") String legacyKey) {
        this(webClient, socketBaseUrl, com.example.timetoeat.global.security.InternalKeys.outgoing(roomKey, legacyKey));
    }

    public WithdrawnPhotoClient(WebClient webClient, String socketBaseUrl, String roomKey) {
        this.webClient = webClient;
        this.socketBaseUrl = socketBaseUrl.replaceFirst("/+$", "");
        this.roomKey = roomKey;
    }

    /** 지웠으면 true. 실패하면 false 를 돌려주고 다음 주기에 다시 시도한다. */
    public boolean deleteUploads(Long memberId) {
        try {
            webClient.delete()
                    .uri(socketBaseUrl + "/api/members/{id}/uploads", memberId)
                    .header("X-Room-Key", roomKey)
                    .retrieve()
                    .toBodilessEntity()
                    .block(WAIT);
            return true;
        } catch (RuntimeException e) {
            log.warn("탈퇴 회원 사진 원본 삭제 실패 member={} ({}), 다음 주기에 다시 시도", memberId, e.toString());
            return false;
        }
    }
}
