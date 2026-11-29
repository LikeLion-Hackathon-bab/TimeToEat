package com.example.timetoeat.domain.member.export;

import jakarta.persistence.LockModeType;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.time.LocalDateTime;
import java.util.Optional;

public interface DataExportRequestRepository extends JpaRepository<DataExportRequest, Long> {

    Optional<DataExportRequest> findFirstByMemberIdOrderByRequestedAtDescIdDesc(Long memberId);

    Optional<DataExportRequest> findFirstByMemberIdAndStatusAndExpiresAtAfterOrderByRequestedAtDescIdDesc(
            Long memberId, DataExportStatus status, LocalDateTime now);

    long countByMemberIdAndRequestedAtGreaterThanEqual(Long memberId, LocalDateTime from);

    Optional<DataExportRequest> findByIdAndMemberId(Long id, Long memberId);

    /** 내려받기 횟수를 잃지 않게 행을 잠그고 갱신한다. */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select r from DataExportRequest r where r.id = :id and r.memberId = :memberId")
    Optional<DataExportRequest> findByIdAndMemberIdForUpdate(@Param("id") Long id, @Param("memberId") Long memberId);

    /** 같은 회원의 요청을 줄 세운다(동시에 눌러도 1건, 하루 횟수 정확히). */
    @Query(value = "select id from member where id = :id for update", nativeQuery = true)
    Long lockMember(@Param("id") Long id);
}
