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
