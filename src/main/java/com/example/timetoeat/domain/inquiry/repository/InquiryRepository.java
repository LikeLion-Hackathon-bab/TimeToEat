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

    // 같은 회원의 동시 등록을 한 줄로 세워 하루 한도를 정확히 센다
    @Query(value = "select id from member where id = :memberId for update", nativeQuery = true)
    Optional<Long> lockMember(@Param("memberId") Long memberId);
}
