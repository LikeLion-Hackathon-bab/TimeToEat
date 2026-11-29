package com.example.timetoeat.domain.friend.repository;

import com.example.timetoeat.domain.friend.entity.FriendRequest;
import com.example.timetoeat.domain.friend.entity.FriendRequestStatus;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import jakarta.persistence.LockModeType;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Optional;

public interface FriendRequestRepository extends JpaRepository<FriendRequest, Long> {

    Optional<FriendRequest> findByPendingKey(String pendingKey);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select r from FriendRequest r where r.pendingKey = :key")
    Optional<FriendRequest> findByPendingKeyForUpdate(@Param("key") String pendingKey);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select r from FriendRequest r where r.id = :id")
    Optional<FriendRequest> findByIdForUpdate(@Param("id") Long id);

    List<FriendRequest> findByReceiverIdAndStatusOrderByIdDesc(Long receiverId, FriendRequestStatus status);

    List<FriendRequest> findByRequesterIdAndStatusOrderByIdDesc(Long requesterId, FriendRequestStatus status);

    long countByReceiverIdAndStatus(Long receiverId, FriendRequestStatus status);

    long countByRequesterIdAndStatus(Long requesterId, FriendRequestStatus status);

    /** 이 회원이 낀 대기 요청(관계 표시용). */
    @Query("select r from FriendRequest r where r.status = 'PENDING' and (r.requesterId = :me or r.receiverId = :me)")
    List<FriendRequest> findPendingInvolving(@Param("me") Long memberId);

    /** requester → receiver 요청이 since 뒤에 거절된 적이 있는지(재요청 제한). */
    @Query("""
            select count(r) > 0 from FriendRequest r
            where r.requesterId = :requester and r.receiverId = :receiver
              and r.status = 'DECLINED' and r.respondedAt > :since
            """)
    boolean declinedSince(@Param("requester") Long requester, @Param("receiver") Long receiver, @Param("since") LocalDateTime since);
}
