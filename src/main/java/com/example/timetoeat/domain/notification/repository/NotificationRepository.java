package com.example.timetoeat.domain.notification.repository;

import com.example.timetoeat.domain.notification.entity.Notification;
import com.example.timetoeat.domain.notification.entity.NotificationCategory;
import com.example.timetoeat.domain.notification.entity.NotificationType;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.time.LocalDateTime;
import java.util.Collection;
import java.util.List;
import java.util.Optional;

public interface NotificationRepository extends JpaRepository<Notification, Long> {

    List<Notification> findByReceiverIdAndCategoryOrderByIdDesc(Long receiverId, NotificationCategory category, Pageable pageable);

    /** 동네 소식: 전체 공개(receiver null) + 나에게 온 소식 */
    @Query("""
            select n from Notification n
            where n.category = com.example.timetoeat.domain.notification.entity.NotificationCategory.LOCAL_NEWS
              and (n.receiverId is null or n.receiverId = :receiverId)
              and n.type in :types
            order by n.id desc
            """)
    List<Notification> findLocalNews(@Param("receiverId") Long receiverId,
                                     @Param("types") Collection<NotificationType> types,
                                     Pageable pageable);

    long countByReceiverIdAndCategoryAndReadFalse(Long receiverId, NotificationCategory category);

    Optional<Notification> findByIdAndReceiverId(Long id, Long receiverId);

    boolean existsByIdAndReceiverId(Long id, Long receiverId);

    /** 내 알림 한 건을 읽음으로. 이미 읽었거나 없으면 0. */
    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("""
            update Notification n set n.read = true, n.readAt = :now
            where n.id = :id and n.receiverId = :receiverId and n.read = false
            """)
    int markReadIfUnread(@Param("id") Long id, @Param("receiverId") Long receiverId, @Param("now") LocalDateTime now);

    /** 내 알림 한 건을 지운다. 지운 행 수(0 이면 없거나 이미 지움). */
    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("delete from Notification n where n.id = :id and n.receiverId = :receiverId")
    int deleteByIdAndReceiver(@Param("id") Long id, @Param("receiverId") Long receiverId);

    boolean existsByDedupKey(String dedupKey);

    Optional<Notification> findByDedupKey(String dedupKey);

    /**
     * 합친 알림이 가리키는 곳을 새 주소로 바꾸고 다시 안 읽음으로 둔다(#502).
     * 읽은 뒤 주소가 바뀌지 않았을 때만 바꾼다(그사이 다른 갱신이 먼저 했으면 0).
     */
    @org.springframework.transaction.annotation.Transactional
    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("""
            update Notification n set n.url = :url, n.read = false, n.readAt = null
            where n.id = :id and n.url = :oldUrl
            """)
    int repoint(@Param("id") Long id, @Param("oldUrl") String oldUrl, @Param("url") String url);

    /** 내 일반 알림 전부 읽음(동네 소식 제외). */
    @Modifying(clearAutomatically = true)
    @Query("""
            update Notification n set n.read = true, n.readAt = :now
            where n.receiverId = :receiverId
              and n.category = com.example.timetoeat.domain.notification.entity.NotificationCategory.ALARM
              and n.read = false
            """)
    int markAllAlarmsRead(@Param("receiverId") Long receiverId, @Param("now") LocalDateTime now);

    /** 화면이 받은 목록의 가장 큰 id 까지만 읽음. 화면을 연 뒤 생긴 알림은 안 읽음으로 남긴다. */
    @Modifying(clearAutomatically = true)
    @Query("""
            update Notification n set n.read = true, n.readAt = :now
            where n.receiverId = :receiverId
              and n.category = com.example.timetoeat.domain.notification.entity.NotificationCategory.ALARM
              and n.read = false
              and n.id <= :upToId
            """)
    int markAlarmsReadUpTo(@Param("receiverId") Long receiverId, @Param("upToId") Long upToId, @Param("now") LocalDateTime now);
}
