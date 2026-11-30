package com.example.timetoeat.domain.moderation.repository;

import com.example.timetoeat.domain.moderation.entity.ModerationAction;
import com.example.timetoeat.domain.report.entity.ReportTargetType;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;

public interface ModerationActionRepository extends JpaRepository<ModerationAction, Long> {
    List<ModerationAction> findByTargetTypeAndTargetIdOrderByIdDesc(ReportTargetType targetType, Long targetId);

    Page<ModerationAction> findAllByOrderByIdDesc(Pageable pageable);
}
