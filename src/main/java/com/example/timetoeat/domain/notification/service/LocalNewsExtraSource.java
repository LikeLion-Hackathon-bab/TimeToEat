package com.example.timetoeat.domain.notification.service;

import com.example.timetoeat.domain.notification.dto.NotificationResponse;
import com.example.timetoeat.domain.notification.entity.NotificationType;

import java.util.Collection;
import java.util.List;

/**
 * 동네소식 목록에 읽을 때 합칠 다른 소식(#805). 알림 표에 복사하지 않는다.
 * 지금은 사장님 소식(merchant 도메인)이 구현한다. 알림 쪽이 가게 쪽에 기대지 않게 이 인터페이스만 본다.
 */
public interface LocalNewsExtraSource {
    /** 지금 보여 줄 소식. 최신순, 많아야 size 개 */
    List<NotificationResponse> localNews(Collection<NotificationType> types, int size);
}
