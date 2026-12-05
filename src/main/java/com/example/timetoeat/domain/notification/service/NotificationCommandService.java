package com.example.timetoeat.domain.notification.service;

import com.example.timetoeat.domain.notification.entity.Notification;
import com.example.timetoeat.domain.notification.entity.NotificationType;
import com.example.timetoeat.domain.notification.repository.NotificationRepository;
import com.example.timetoeat.infra.push.PushMessage;
import com.example.timetoeat.infra.push.PushSender;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

import java.time.Clock;
import java.time.LocalDateTime;

@Slf4j
@Service
@RequiredArgsConstructor
public class NotificationCommandService {

    private final NotificationRepository repository;
    private final PushSender pushSender;
    private final DeletedNotificationKeys deletedKeys;
    private final Clock clock;
    private final NotificationSettingService settings;

    /**
     * 일반 알림 1건 생성. 같은 dedupKey 가 이미 있거나 회원이 지운 적이 있으면 만들지 않는다(RabbitMQ 재전달·리마인더 재실행 대비).
     * 생성 후 웹 푸시 발송을 시도한다(실패해도 알림 저장은 유지).
     * 회원이 알림 설정에서 끈 묶음·방해 금지 시간·광고 미동의면 푸시만 건너뛴다. 알림함에는 남는다.
     * 트랜잭션을 두지 않는다: 중복 키 충돌을 잡아도 바깥 트랜잭션이 rollback-only 가 되지 않게
     * saveAndFlush 가 자기 트랜잭션에서 끝나도록 한다.
     */
    public void notify(Long receiverId, NotificationType type, String title, String body, String url, String dedupKey) {
        if (receiverId == null) return;
        if (dedupKey != null && (repository.existsByDedupKey(dedupKey) || deletedKeys.wasDeleted(dedupKey))) {
            log.debug("notification skipped (duplicate) key={}", dedupKey);
            return;
        }
        try {
            repository.saveAndFlush(Notification.builder()
                    .receiverId(receiverId).type(type).title(title).body(body).url(url).dedupKey(dedupKey)
                    .build());
        } catch (DataIntegrityViolationException duplicate) {
            log.debug("notification skipped (unique) key={}", dedupKey);
            return;
        }
        if (!settings.allowsPush(receiverId, type)) {
            log.debug("push skipped by setting receiver={} type={}", receiverId, type);
            return;
        }
        try {
            pushSender.send(receiverId, new PushMessage(title, body, url));
        } catch (RuntimeException e) {
            log.warn("push send failed receiver={} type={} msg={}", receiverId, type, e.getMessage());
        }
    }

    /**
     * 같은 dedupKey 로 합쳐지는 알림에 새 사건이 오면, 새 알림을 만들지 않고 남은 알림이 새 주소를 가리키게 한 뒤
     * 다시 안 읽음으로 둔다(#502). 합치지 않으면 남은 알림이 옛 대상(예: 이미 거절한 초대장)을 연다.
     * newer 는 남은 알림의 주소를 받아 이번 사건이 더 새것인지 답한다. 늦게 온 옛 사건(재전달)은 주소를 되돌리지 않는다.
     * 이미 읽은 알림이 다시 안 읽음이 될 때만 푸시를 다시 보낸다. 안 읽은 채로 남아 있으면 조용히 주소만 바꾼다
     * (취소·재전송을 되풀이해 푸시를 쏟지 못하게 하려고 합치는 것이므로).
     * 같은 키가 없으면 {@link #notify} 와 같다(회원이 지운 키면 만들지 않는다).
     */
    public void notifyOrRepoint(Long receiverId, NotificationType type, String title, String body, String url, String dedupKey,
                                java.util.function.Predicate<String> newer) {
        if (receiverId == null) return;
        if (dedupKey == null || url == null) {
            notify(receiverId, type, title, body, url, dedupKey);
            return;
        }
        var existing = repository.findByDedupKey(dedupKey);
        if (existing.isEmpty()) {
            notify(receiverId, type, title, body, url, dedupKey);
            // 동시에 온 다른 사건이 같은 키로 먼저 만들었으면 아래에서 이번 주소로 맞춘다
            existing = repository.findByDedupKey(dedupKey);
            if (existing.isEmpty()) return;
        }
        Notification n = existing.get();
        if (!receiverId.equals(n.getReceiverId()) || url.equals(n.getUrl())) return; // 같은 사건(재전달) 또는 방금 만든 알림
        if (n.getUrl() != null && !newer.test(n.getUrl())) return;
        boolean wasRead = n.isRead();
        if (repository.repoint(n.getId(), n.getUrl(), url) == 0) return;
        log.debug("notification repointed key={} url={}", dedupKey, url);
        if (!wasRead || !settings.allowsPush(receiverId, type)) return;
        try {
            pushSender.send(receiverId, new PushMessage(title, body, url));
        } catch (RuntimeException e) {
            log.warn("push send failed receiver={} type={} msg={}", receiverId, type, e.getMessage());
        }
    }

    /**
     * 읽음은 조건부 update 한 문장으로 한다. 읽어 둔 엔티티를 고치면 그사이 지워진 행에 update 가 0행이 되어 500 이었다(#401).
     * 이미 읽은 알림은 그대로 204(멱등), 없거나 남의 알림이면 404.
     */
    @Transactional
    public void markRead(Long meId, Long notificationId) {
        if (repository.markReadIfUnread(notificationId, meId, LocalDateTime.now(clock)) > 0) return;
        if (!repository.existsByIdAndReceiverId(notificationId, meId)) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "알림을 찾을 수 없습니다.");
        }
    }

    @Transactional
    public int markAllRead(Long meId) {
        return markAllRead(meId, null);
    }

    /** upToId 가 있으면 그 id 까지만 읽음 처리한다(모두 읽음을 누르는 사이 들어온 알림은 안 읽음 유지). */
    @Transactional
    public int markAllRead(Long meId, Long upToId) {
        LocalDateTime now = LocalDateTime.now(clock);
        return upToId == null
                ? repository.markAllAlarmsRead(meId, now)
                : repository.markAlarmsReadUpTo(meId, upToId, now);
    }

    /**
     * 조건부 delete 한 문장. 동시에 두 번 지우면 늦은 쪽 delete 가 0행이 되어 500 이었다(#401).
     * 지운 행이 없으면(이미 지웠거나 남의 알림) 404.
     */
    @Transactional
    public void delete(Long meId, Long notificationId) {
        // 행과 함께 dedup_key 가 사라져도 같은 알림을 다시 만들지 않게, 지우기 전에 표시를 남긴다(#402)
        repository.findByIdAndReceiverId(notificationId, meId).ifPresent(n -> deletedKeys.remember(n.getDedupKey()));
        if (repository.deleteByIdAndReceiver(notificationId, meId) == 0) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "알림을 찾을 수 없습니다.");
        }
    }
}
