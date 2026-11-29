package com.example.timetoeat.domain.report.repository;

import com.example.timetoeat.domain.report.entity.Report;
import com.example.timetoeat.domain.report.entity.ReportStatus;
import com.example.timetoeat.domain.report.entity.ReportTargetType;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import jakarta.persistence.LockModeType;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.time.LocalDateTime;
import java.util.Collection;
import java.util.List;

public interface ReportRepository extends JpaRepository<Report, Long> {

    boolean existsByReporterIdAndTargetTypeAndTargetId(Long reporterId, ReportTargetType targetType, Long targetId);

    List<Report> findByReporterIdOrderByIdDesc(Long reporterId);

    long countByReporterIdAndCreatedAtGreaterThanEqual(Long reporterId, LocalDateTime since);

    // 관리자: 대기 중 신고는 오래된 것부터, 처리된 신고는 최근 것부터 본다(정렬은 Pageable)
    Page<Report> findByStatus(ReportStatus status, Pageable pageable);

    long countByTargetTypeAndTargetId(ReportTargetType targetType, Long targetId);

    /** 처리 전에 대상만 읽는다(엔티티를 미리 올리지 않아 잠금 뒤 최신 값을 읽게 한다). 결과는 [targetType, targetId]. */
    @Query("select r.targetType, r.targetId from Report r where r.id = :id")
    List<Object[]> findTargetById(@Param("id") Long id);

    /** 목록 한 쪽의 대상별 신고 수를 한 번에 센다(idx_report_target). 결과는 [targetType, targetId, count]. */
    @Query("""
            select r.targetType, r.targetId, count(r) from Report r
            where r.targetType = :type and r.targetId in :ids
            group by r.targetType, r.targetId
            """)
    List<Object[]> countByTargets(@Param("type") ReportTargetType type, @Param("ids") Collection<Long> ids);

    /**
     * 같은 대상의 대기 신고를 id 순서로 모두 쓰기 잠금한다.
     * 두 관리자가 같은 대상의 다른 신고를 동시에 처리해도 같은 순서로 잠그므로 교착이 생기지 않고, 늦은 쪽은 기다린 뒤 처리 끝난 상태를 본다.
     */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("""
            select r from Report r
            where r.targetType = :type and r.targetId = :id
              and r.status = com.example.timetoeat.domain.report.entity.ReportStatus.RECEIVED
            order by r.id
            """)
    List<Report> lockOpenByTarget(@Param("type") ReportTargetType type, @Param("id") Long id);
}
