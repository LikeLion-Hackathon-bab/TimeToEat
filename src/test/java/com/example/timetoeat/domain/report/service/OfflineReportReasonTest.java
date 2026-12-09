package com.example.timetoeat.domain.report.service;

import com.example.timetoeat.domain.report.dto.CreateReportRequest;
import com.example.timetoeat.domain.report.entity.Report;
import com.example.timetoeat.domain.report.entity.ReportReason;
import com.example.timetoeat.domain.report.entity.ReportTargetType;
import com.example.timetoeat.domain.report.repository.ReportRepository;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import java.time.Clock;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

/** 밥약에서 만난 사람 신고 사유(E-06). 내용 없이도 받고, 저장 열(VARCHAR 20)에 들어간다. */
class OfflineReportReasonTest {
    private final ReportRepository reports = mock(ReportRepository.class);
    private final ReportTargetResolver targets = mock(ReportTargetResolver.class);
    private final ReportService service = new ReportService(reports, targets, Clock.systemUTC(), mock(com.example.timetoeat.domain.article.service.ArticleAccess.class));

    @Test
    void 노쇼_신고는_내용_없이_받는다() {
        when(targets.ownerOf(ReportTargetType.MEMBER, 7L)).thenReturn(Optional.of(7L));
        when(reports.saveAndFlush(any(Report.class))).thenAnswer(i -> i.getArgument(0));

        service.create(1L, new CreateReportRequest(ReportTargetType.MEMBER, 7L, ReportReason.NO_SHOW, null));

        ArgumentCaptor<Report> saved = ArgumentCaptor.forClass(Report.class);
        verify(reports).saveAndFlush(saved.capture());
        assertEquals(ReportReason.NO_SHOW, saved.getValue().getReason());
    }

    @Test
    void 새_사유_이름은_열_길이_안에_든다() {
        for (ReportReason r : ReportReason.values()) assertTrue(r.name().length() <= 20, r.name());
    }
}
