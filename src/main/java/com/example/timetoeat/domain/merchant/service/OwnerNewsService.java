package com.example.timetoeat.domain.merchant.service;

import com.example.timetoeat.domain.merchant.dto.OwnerDtos.*;
import com.example.timetoeat.domain.merchant.entity.Merchant;
import com.example.timetoeat.domain.merchant.entity.OwnerNews;
import com.example.timetoeat.domain.merchant.entity.OwnerNewsStatus;
import com.example.timetoeat.domain.merchant.exception.OwnerErrorCode;
import com.example.timetoeat.domain.merchant.repository.MerchantRepository;
import com.example.timetoeat.domain.merchant.repository.OwnerNewsRepository;
import com.example.timetoeat.domain.notification.entity.NotificationType;
import com.example.timetoeat.global.error.exception.CustomException;
import com.example.timetoeat.global.image.ImageUrlPolicy;
import lombok.RequiredArgsConstructor;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Clock;
import java.time.LocalDateTime;
import java.util.Objects;
import java.util.Set;

/**
 * 사장님 동네소식 쓰기·고치기·지우기(#805). 내 가게 소식만 다룬다(다른 가게 소식은 없는 것과 같은 404).
 * 고치기·지우기는 받은 version 이 지금 version 과 같아야 한다(두 창에서 고쳐 덮어쓰기 막기, 다르면 409).
 */
@Service
@RequiredArgsConstructor
@Transactional
public class OwnerNewsService {

    public static final Set<NotificationType> KINDS =
            Set.of(NotificationType.COMMERCIAL_NEWS, NotificationType.DISCOUNT_NEWS, NotificationType.MEAL_NEWS);
    public static final int MAX_DAYS = 60;
    public static final int MAX_LIVE = 10;
    private static final int MAX_PAGE = 50;

    private final OwnerAccess access;
    private final MerchantRepository merchants;
    private final OwnerNewsRepository news;
    private final ImageUrlPolicy imageUrlPolicy;
    private final Clock clock;

    @Transactional(readOnly = true)
    public Page<NewsView> list(Long meId, int page, int size) {
        Merchant m = access.approvedMerchant(meId);
        LocalDateTime now = LocalDateTime.now(clock);
        return news.findMine(m.getId(), OwnerNewsStatus.DELETED,
                        PageRequest.of(Math.max(page, 0), Math.min(Math.max(size, 1), MAX_PAGE)))
                .map(n -> NewsView.from(n, now));
    }

    @Transactional(readOnly = true)
    public NewsView get(Long meId, Long newsId) {
        return NewsView.from(mine(access.approvedMerchant(meId), newsId), LocalDateTime.now(clock));
    }

    public NewsView create(Long meId, NewsRequest req) {
        Merchant m = access.approvedMerchant(meId);
        merchants.findByIdForUpdate(m.getId()); // 같은 가게의 동시 쓰기를 한 줄로 세워 개수 제한을 지킨다
        LocalDateTime now = LocalDateTime.now(clock);
        Valid v = validate(req, now);
        if (news.countLive(m.getId(), OwnerNewsStatus.POSTED, now) >= MAX_LIVE)
            throw new CustomException(OwnerErrorCode.TOO_MANY_NEWS);
        OwnerNews n = news.saveAndFlush(new OwnerNews(m, meId, v.kind, v.title, v.body, v.imageUrl, v.startAt, v.endAt));
        return NewsView.from(n, now);
    }

    public NewsView update(Long meId, Long newsId, NewsRequest req) {
        Merchant m = access.approvedMerchant(meId);
        OwnerNews n = mine(m, newsId);
        checkVersion(n, req == null ? null : req.version());
        if (n.getStatus() == OwnerNewsStatus.HIDDEN) throw new CustomException(OwnerErrorCode.NEWS_HIDDEN);
        LocalDateTime now = LocalDateTime.now(clock);
        Valid v = validate(req, now);
        n.edit(v.kind, v.title, v.body, v.imageUrl, v.startAt, v.endAt);
        news.flush();
        return NewsView.from(n, now);
    }

    public void delete(Long meId, Long newsId, Long version) {
        Merchant m = access.approvedMerchant(meId);
        OwnerNews n = mine(m, newsId);
        checkVersion(n, version);
        n.delete();
        news.flush();
    }

    private OwnerNews mine(Merchant m, Long newsId) {
        return news.findById(newsId)
                .filter(n -> n.getMerchant().getId().equals(m.getId()))
                .filter(n -> n.getStatus() != OwnerNewsStatus.DELETED)
                .orElseThrow(() -> new CustomException(OwnerErrorCode.NEWS_NOT_FOUND));
    }

    private static void checkVersion(OwnerNews n, Long version) {
        if (version == null) throw new CustomException(OwnerErrorCode.INVALID_INPUT);
        if (!Objects.equals(n.getVersion(), version)) throw new CustomException(OwnerErrorCode.NEWS_CONFLICT);
    }

    private record Valid(NotificationType kind, String title, String body, String imageUrl,
                         LocalDateTime startAt, LocalDateTime endAt) {}

    private Valid validate(NewsRequest req, LocalDateTime now) {
        if (req == null) throw new CustomException(OwnerErrorCode.INVALID_INPUT);
        if (req.kind() == null || !KINDS.contains(req.kind())) throw new CustomException(OwnerErrorCode.INVALID_KIND);
        String title = OwnerText.title(req.title());
        String body = OwnerText.body(req.body());
        String image = req.imageUrl() == null || req.imageUrl().isBlank() ? null : req.imageUrl().strip();
        if (image != null && !imageUrlPolicy.isAllowed(image)) throw new CustomException(OwnerErrorCode.IMAGE_NOT_ALLOWED);
        LocalDateTime start = req.startAt() == null ? now : req.startAt();
        LocalDateTime end = req.endAt();
        if (end == null || !end.isAfter(start) || !end.isAfter(now) || end.isAfter(start.plusDays(MAX_DAYS))
                || start.isAfter(now.plusDays(MAX_DAYS)))
            throw new CustomException(OwnerErrorCode.INVALID_PERIOD);
        return new Valid(req.kind(), title, body, image, start, end);
    }
}
