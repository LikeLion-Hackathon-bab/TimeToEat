package com.example.timetoeat.domain.inquiry.repository;

import com.example.timetoeat.domain.inquiry.entity.Inquiry;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.time.LocalDateTime;
import java.util.Optional;

public interface InquiryRepository extends JpaRepository<Inquiry, Long> {

    Optional<Inquiry> findByMember_IdAndIdempotencyKey(Long memberId, String idempotencyKey);

    Optional<Inquiry> findByIdAndMember_Id(Long id, Long memberId);

    Page<Inquiry> findByMember_Id(Long memberId, Pageable pageable);

    // [start, end)
    long countByMember_IdAndCreatedAtGreaterThanEqualAndCreatedAtLessThan(Long memberId, LocalDateTime start, LocalDateTime end);

    // 관리자 목록(#826)
    Page<Inquiry> findByStatus(com.example.timetoeat.domain.inquiry.entity.InquiryStatus status, Pageable pageable);

    // 답변 적기: 두 관리자가 같이 눌러도 알림은 한 번만 가게 행을 잠근다
    @org.springframework.data.jpa.repository.Lock(jakarta.persistence.LockModeType.PESSIMISTIC_WRITE)
    @Query("select i from Inquiry i where i.id = :id")
    Optional<Inquiry> findByIdForUpdate(@Param("id") Long id);

    // 같은 회원의 동시 등록을 한 줄로 세워 하루 한도를 정확히 센다
    @Query(value = "select id from member where id = :memberId for update", nativeQuery = true)
    Optional<Long> lockMember(@Param("memberId") Long memberId);
}
