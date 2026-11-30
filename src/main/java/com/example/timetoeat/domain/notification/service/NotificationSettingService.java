package com.example.timetoeat.domain.notification.service;

import com.example.timetoeat.domain.notification.dto.NotificationSettingResponse;
import com.example.timetoeat.domain.notification.dto.NotificationSettingUpdateRequest;
import com.example.timetoeat.domain.notification.entity.NotificationSetting;
import com.example.timetoeat.domain.notification.entity.NotificationType;
import com.example.timetoeat.domain.notification.repository.NotificationSettingRepository;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.dao.ConcurrencyFailureException;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.server.ResponseStatusException;

import java.time.Clock;
import java.time.LocalDateTime;
import java.time.LocalTime;

@Slf4j
@Service
@RequiredArgsConstructor
public class NotificationSettingService {

    private final NotificationSettingRepository repository;
    private final TransactionTemplate tx;
    private final Clock clock;
    /** 약관 동의 기능이 구현체를 둔다. 없으면 아무도 동의하지 않은 것으로 본다(광고 푸시 0건). */
    private final ObjectProvider<MarketingConsentLookup> marketingConsent;

    @Transactional(readOnly = true)
    public NotificationSettingResponse get(Long memberId) {
        return NotificationSettingResponse.from(load(memberId));
    }

    /**
     * 행을 잠그고 바꾼다(시작·끝 같은지 검사가 다른 기기 수정과 엇갈리지 않게).
     * 처음 바꾸는 회원은 행을 새로 만든다. 두 기기에서 동시에 처음 저장하면 한쪽이 기본 키 충돌이나 잠금 교착으로 실패하므로
     * 그때는 다른 쪽이 만든 행 위에 한 번 더 적용한다.
     */
    public NotificationSettingResponse update(Long memberId, NotificationSettingUpdateRequest req) {
        try {
            return tx.execute(s -> apply(memberId, req));
        } catch (DataIntegrityViolationException | ConcurrencyFailureException firstInsertRace) {
            log.debug("notification_setting insert race member={}", memberId);
            return tx.execute(s -> apply(memberId, req));
        }
    }

    private NotificationSettingResponse apply(Long memberId, NotificationSettingUpdateRequest req) {
        NotificationSetting s = repository.findForUpdate(memberId).orElseGet(() -> NotificationSetting.defaults(memberId));
        if (req.pushEnabled() != null) s.changePush(req.pushEnabled());
        if (req.activity() != null) s.changeActivity(req.activity());
        if (req.meal() != null) s.changeMeal(req.meal());
        if (req.benefit() != null) s.changeBenefit(req.benefit());
        if (req.news() != null) s.changeNews(req.news());
        if (req.quietEnabled() != null) s.changeQuietEnabled(req.quietEnabled());
        s.changeQuietHours(time(req.quietStart()), time(req.quietEnd()));
        if (s.getQuietStart().equals(s.getQuietEnd())) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "방해 금지 시작과 끝 시간이 같아요. 다르게 골라 주세요.");
        }
        return NotificationSettingResponse.from(repository.saveAndFlush(s));
    }

    /**
     * 이 회원에게 이 유형을 지금 푸시해도 되는지. 설정을 읽지 못하면 기본값으로 판단한다
     * (설정 조회 실패 때문에 약속 알림 같은 중요한 푸시가 통째로 사라지지 않게).
     */
    public boolean allowsPush(Long memberId, NotificationType type) {
        NotificationSetting s;
        try {
            s = load(memberId);
        } catch (RuntimeException e) {
            log.warn("notification setting load failed member={} msg={}", memberId, e.getMessage());
            s = NotificationSetting.defaults(memberId);
        }
        boolean marketing = type.advertising() && marketingAgreed(memberId);
        return NotificationPushPolicy.allows(s, type, marketing, LocalDateTime.now(clock));
    }

    private boolean marketingAgreed(Long memberId) {
        MarketingConsentLookup lookup = marketingConsent.getIfAvailable();
        if (lookup == null) return false;
        try {
            return lookup.agreed(memberId);
        } catch (RuntimeException e) {
            log.warn("marketing consent load failed member={} msg={}", memberId, e.getMessage());
            return false; // 동의를 확인하지 못하면 광고는 보내지 않는다
        }
    }

    private NotificationSetting load(Long memberId) {
        return repository.findById(memberId).orElseGet(() -> NotificationSetting.defaults(memberId));
    }

    private static LocalTime time(String hhmm) {
        return hhmm == null ? null : LocalTime.parse(hhmm);
    }
}
