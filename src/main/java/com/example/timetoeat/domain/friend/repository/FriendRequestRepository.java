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

    /**
     * 받은 사람이 me 인 요청의 보낸 사람 id. 엔티티를 영속성 컨텍스트에 올리지 않으려고 값만 읽는다.
     * 엔티티를 먼저 올려 두면 뒤의 잠금 조회가 같은 인스턴스를 돌려줘, 그사이 커밋된 취소·거절을 못 본다.
     */
    @Query("select r.requesterId from FriendRequest r where r.id = :id and r.receiverId = :me")
    Optional<Long> findRequesterIdForReceiver(@Param("id") Long id, @Param("me") Long receiverId);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select r from FriendRequest r where r.pendingKey = :key")
    Optional<FriendRequest> findByPendingKeyForUpdate(@Param("key") String pendingKey);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select r from FriendRequest r where r.id = :id")
    Optional<FriendRequest> findByIdForUpdate(@Param("id") Long id);

    List<FriendRequest> findByReceiverIdAndStatusOrderByIdDesc(Long receiverId, FriendRequestStatus status,
                                                               org.springframework.data.domain.Pageable page);

    List<FriendRequest> findByRequesterIdAndStatusOrderByIdDesc(Long requesterId, FriendRequestStatus status,
                                                                org.springframework.data.domain.Pageable page);

    long countByReceiverIdAndStatus(Long receiverId, FriendRequestStatus status);

    long countByRequesterIdAndStatus(Long requesterId, FriendRequestStatus status);

    /** since 뒤에 새로 보낸 요청 수(상태와 상관없이). */
    long countByRequesterIdAndCreatedAtAfter(Long requesterId, LocalDateTime since);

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
