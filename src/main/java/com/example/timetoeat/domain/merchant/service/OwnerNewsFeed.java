package com.example.timetoeat.domain.merchant.service;

import com.example.timetoeat.domain.merchant.entity.MerchantStatus;
import com.example.timetoeat.domain.merchant.entity.OwnerNews;
import com.example.timetoeat.domain.merchant.entity.OwnerNewsStatus;
import com.example.timetoeat.domain.merchant.repository.OwnerNewsRepository;
import com.example.timetoeat.domain.notification.dto.NotificationResponse;
import com.example.timetoeat.domain.notification.entity.NotificationCategory;
import com.example.timetoeat.domain.notification.entity.NotificationType;
import com.example.timetoeat.domain.notification.service.LocalNewsExtraSource;
import lombok.RequiredArgsConstructor;
import org.springframework.data.domain.PageRequest;
import org.springframework.stereotype.Component;

import java.time.Clock;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.Collection;
import java.util.List;

/**
 * 사장님 소식을 동네소식 목록 한 줄 모양으로 준다(#805).
 * 게시 중이고 기간 안이며 가게가 승인 상태인 것만. 내린 소식·지운 소식·정지된 가게 소식은 빠진다.
 * createdAt 은 게시 시작 시각이다(예약한 소식이 시작될 때 맨 위에 보이게).
 */
@Component
@RequiredArgsConstructor
class OwnerNewsFeed implements LocalNewsExtraSource {
    private static final DateTimeFormatter DAY = DateTimeFormatter.ofPattern("M.d");

    private final OwnerNewsRepository news;
    private final Clock clock;

    @Override
    public List<NotificationResponse> localNews(Collection<NotificationType> types, int size) {
        List<NotificationType> kinds = types.stream().filter(OwnerNewsService.KINDS::contains).toList();
        if (kinds.isEmpty() || size <= 0) return List.of();
        LocalDateTime now = LocalDateTime.now(clock);
        return news.findFeed(OwnerNewsStatus.POSTED, MerchantStatus.APPROVED, now, kinds, PageRequest.of(0, size))
                .stream().map(OwnerNewsFeed::row).toList();
    }

    private static NotificationResponse row(OwnerNews n) {
        String period = n.getStartAt().format(DAY) + " ~ " + n.getEndAt().format(DAY);
        return new NotificationResponse(n.getId(), NotificationCategory.LOCAL_NEWS.name(), n.getKind().name(),
                n.getTitle(), n.getBody(), null, n.getImageUrl(), period, true, n.getStartAt(),
                NotificationResponse.SOURCE_OWNER, n.getMerchant().getName(), n.getMerchant().getKakaoPlaceUrl());
    }
}
