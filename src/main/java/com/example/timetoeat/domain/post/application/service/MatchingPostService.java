package com.example.timetoeat.domain.post.application.service;

import com.example.timetoeat.domain.invitation.adap.in.dto.InvitationSocketRequestDto;
import com.example.timetoeat.domain.invitation.domain.vo.InvitationId;
import com.example.timetoeat.domain.participation.adap.in.dto.ParticipationSocketDto;
import com.example.timetoeat.domain.post.adap.in.dto.PostDetailsDto;
import com.example.timetoeat.domain.post.adap.in.dto.RecentMenuDto;
import com.example.timetoeat.domain.post.adap.in.dto.WebSocketRequestDto;
import com.example.timetoeat.domain.post.domain.vo.post.PostId;
import org.springframework.beans.factory.annotation.Value;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;
import org.springframework.web.reactive.function.client.WebClient;

import java.util.List;

@Component
@Slf4j
public class MatchingPostService {

    private static final java.time.Duration CONSUMER_WAIT = java.time.Duration.ofSeconds(6);

    private final WebClient webClient;
    private final String socketBaseUrl;
    private final String roomKey;

    /** Spring → Socket 방향 키(SPRING_TO_SOCKET_KEY), 없으면 예전 ROOM_RESULT_KEY(RX-6). */
    @org.springframework.beans.factory.annotation.Autowired
    public MatchingPostService(WebClient webClient, @Value("${matching.socket-base-url}") String socketBaseUrl,
                               @Value("${SPRING_TO_SOCKET_KEY:}") String roomKey, @Value("${ROOM_RESULT_KEY:}") String legacyKey) {
        this(webClient, socketBaseUrl, com.example.timetoeat.global.security.InternalKeys.outgoing(roomKey, legacyKey));
    }

    public MatchingPostService(WebClient webClient, String socketBaseUrl, String roomKey) {
        this.roomKey = roomKey;
        this.webClient = webClient;
        this.socketBaseUrl = socketBaseUrl.replaceFirst("/+$", "");
    }

    /**
     * matching-queue 소비자(마감·완료·만료 이벤트)가 부른다. 응답을 기다리고, 실패하면 예외를 던진다(#402).
     * 예전에는 subscribe 만 하고 돌아가 Socket 이 실패해도 메시지가 ack 돼 대기실이 영영 안 만들어졌다.
     * 예외는 리스너 재시도(application-prod.yml, 5번)를 타고 그래도 실패하면 dead-letter 큐에 남는다.
     * 기다리는 시간은 WebClient 응답 제한(matching.socket-timeout-millis, 기본 5초)보다 조금 길다.
     */
    public void sendAnnouncement(PostId postId,
                                 PostDetailsDto postDetails,
                                 List<ParticipationSocketDto> paricipations,
                                 List<RecentMenuDto> recentMenus) {
        try {
            var response = announcementRequest(postId, postDetails, paricipations, recentMenus, false).block(CONSUMER_WAIT);
            log.info("공지 웹소켓 서버로 요청 성공: {}", response == null ? null : response.getStatusCode());
        } catch (RuntimeException e) {
            log.warn("공지 웹소켓 서버로 요청 실패(재시도) post={}: {}", postId.getId(), e.getMessage());
            throw e;
        }
    }

    public void ensureAnnouncement(PostId id, PostDetailsDto details, List<ParticipationSocketDto> people, List<RecentMenuDto> menus) {
        announcementRequest(id, details, people, menus, true).block(java.time.Duration.ofSeconds(4));
    }

    private reactor.core.publisher.Mono<org.springframework.http.ResponseEntity<Void>> announcementRequest(
            PostId postId, PostDetailsDto postDetails, List<ParticipationSocketDto> paricipations, List<RecentMenuDto> recentMenus,
            boolean authoritative) {
        WebSocketRequestDto requestDto = new WebSocketRequestDto(
                String.valueOf(postId.getId()),
                postDetails.location(),
                String.valueOf(postDetails.meetingAt()),
                paricipations,
                recentMenus
        );

        return webClient.post()
                // authoritative=true: 입장 API 가 DB 참여자 목록을 보낸다. Socket 은 없는 참가자를 뺀다(리뷰 S2)
                .uri(socketBaseUrl + "/api/announcement/{announcementId}?authoritative={a}", requestDto.announcementId(), authoritative)
                .header("X-Room-Key", roomKey)
                .bodyValue(requestDto)
                .retrieve()
                .toBodilessEntity();
    }

    public void ensureInvitation(InvitationId invitationId,
                               List<ParticipationSocketDto> participations,
                               List<RecentMenuDto> recentMenus) {
        ensureInvitationRoom(String.valueOf(invitationId.id()), participations, recentMenus);
    }

    /**
     * 초대 대기실 준비. roomName 은 1:1 초대면 초대 id("12"), 그룹 초대면 "g" + 그룹 id("g3", #399).
     * Socket 은 방 이름을 invitation:{roomName} 로 쓰고, 결과 저장 때 이 값으로 1:1·그룹을 가른다.
     */
    public void ensureInvitationRoom(String roomName,
                                     List<ParticipationSocketDto> participations,
                                     List<RecentMenuDto> recentMenus) {

        InvitationSocketRequestDto requestDto = new InvitationSocketRequestDto(
                roomName,
                participations,
                recentMenus
        );

        webClient.post()
                .uri(socketBaseUrl + "/api/invitation/{invitationId}?authoritative=true", requestDto.invitationId())
                .header("X-Room-Key", roomKey)
                .bodyValue(requestDto)
                .retrieve()
                .toBodilessEntity()
                .block(java.time.Duration.ofSeconds(4));
    }

    /**
     * 대기실 나가기 알림(F46).
     * 커밋 뒤에 부르고 결과를 기다리지 않는다. 실패는 로그만 남긴다(Spring 상태가 기준이다).
     */
    public void leaveAnnouncement(long postId, long userId, boolean dissolve) {
        leave("/api/announcement/{id}/leave", postId, userId, dissolve);
    }

    /**
     * 작성자가 공고를 취소해 대기실을 닫는다(E2E-11). reason 은 쿼리로 보낸다: 본문에 모르는 칸이 있으면
     * 옛 Socket 이 400을 주지만 쿼리는 무시하므로, 옛 Socket 도 방은 닫고 기본 문구만 보인다.
     */
    public void closeCanceledAnnouncement(long postId, long ownerId) {
        leave("/api/announcement/{id}/leave?reason=announcement-canceled", postId, ownerId, true);
    }

    public void leaveInvitation(long invitationId, long userId) {
        leave("/api/invitation/{id}/leave", invitationId, userId, true);
    }

    /** 그룹 초대 대기실 나가기(#399). 방 이름은 invitation:g{groupId}. */
    public void leaveInvitationGroup(long groupId, long userId, boolean dissolve) {
        leave("/api/invitation/{id}/leave", "g" + groupId, userId, dissolve);
    }

    private void leave(String path, Object id, long userId, boolean dissolve) {
        webClient.post()
                .uri(socketBaseUrl + path, id)
                .header("X-Room-Key", roomKey)
                .bodyValue(java.util.Map.of("userId", String.valueOf(userId), "dissolve", dissolve))
                .retrieve()
                .toBodilessEntity()
                .timeout(java.time.Duration.ofSeconds(4))
                // Socket 이 다시 뜨는 몇 초 동안 보낸 알림이 사라지지 않게, 연결 실패·5xx·시간 초과만 약 20초 동안 다시 보낸다.
                // Socket 의 leave 는 같은 요청을 여러 번 받아도 결과가 같다.
                .retryWhen(reactor.util.retry.Retry.backoff(5, java.time.Duration.ofSeconds(1))
                        .maxBackoff(java.time.Duration.ofSeconds(8))
                        .filter(MatchingPostService::retryableLeaveError)
                        // 다 써도 실패하면 "Retries exhausted" 대신 마지막 원인을 로그에 남긴다
                        .onRetryExhaustedThrow((spec, signal) -> signal.failure()))
                .subscribe(
                        r -> log.info("대기실 나가기 알림 성공 {} id={} user={} dissolve={}", path, id, userId, dissolve),
                        e -> log.warn("대기실 나가기 알림 실패 {} id={} user={} msg={}", path, id, userId, e.getMessage()));
    }

    static boolean retryableLeaveError(Throwable e) {
        if (e instanceof org.springframework.web.reactive.function.client.WebClientResponseException r) {
            return r.getStatusCode().is5xxServerError();
        }
        return e instanceof org.springframework.web.reactive.function.client.WebClientRequestException
                || e instanceof java.io.IOException
                || e instanceof java.util.concurrent.TimeoutException;
    }
}
