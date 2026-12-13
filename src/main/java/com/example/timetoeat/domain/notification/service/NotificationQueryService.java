package com.example.timetoeat.domain.notification.service;

import com.example.timetoeat.domain.notification.dto.NotificationResponse;
import com.example.timetoeat.domain.notification.entity.NotificationCategory;
import com.example.timetoeat.domain.notification.entity.NotificationType;
import com.example.timetoeat.domain.notification.repository.NotificationRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.data.domain.PageRequest;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.Comparator;
import java.util.List;

@Service
@RequiredArgsConstructor
@Transactional(readOnly = true)
public class NotificationQueryService {

    private static final int MAX_SIZE = 100;

    private final NotificationRepository repository;
    private final List<LocalNewsExtraSource> extras;

    public List<NotificationResponse> list(Long meId, NotificationCategory category,
                                           Collection<NotificationType> newsTypes, int size) {
        var page = PageRequest.of(0, Math.max(1, Math.min(size, MAX_SIZE)));
        if (category == NotificationCategory.LOCAL_NEWS) {
            Collection<NotificationType> types = (newsTypes == null || newsTypes.isEmpty())
                    ? Arrays.stream(NotificationType.values())
                        .filter(t -> t.category() == NotificationCategory.LOCAL_NEWS).toList()
                    : newsTypes.stream().filter(t -> t.category() == NotificationCategory.LOCAL_NEWS).toList();
            if (types.isEmpty()) return List.of();
            List<NotificationResponse> notices = repository.findLocalNews(meId, types, page).stream()
                    .map(NotificationResponse::from).toList();
            if (extras.isEmpty()) return notices;
            // 사장님 소식은 읽을 때 합친다(#805). 보인 시각(createdAt) 최신순으로 섞고 size 개만 준다
            List<NotificationResponse> merged = new ArrayList<>(notices);
            extras.forEach(x -> merged.addAll(x.localNews(types, page.getPageSize())));
            merged.sort(Comparator.comparing(NotificationResponse::createdAt,
                    Comparator.nullsLast(Comparator.reverseOrder())));
            return merged.size() > page.getPageSize() ? List.copyOf(merged.subList(0, page.getPageSize())) : merged;
        }
        return repository.findByReceiverIdAndCategoryOrderByIdDesc(meId, NotificationCategory.ALARM, page)
                .stream().map(NotificationResponse::from).toList();
    }

    public long unreadAlarmCount(Long meId) {
        return repository.countByReceiverIdAndCategoryAndReadFalse(meId, NotificationCategory.ALARM);
    }
}
