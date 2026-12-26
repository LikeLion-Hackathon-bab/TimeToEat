package com.example.timetoeat.domain.inquiry.service;

import com.example.timetoeat.domain.inquiry.dto.admin.AdminInquiryDetail;
import com.example.timetoeat.domain.inquiry.dto.admin.AdminInquiryItem;
import com.example.timetoeat.domain.inquiry.entity.Inquiry;
import com.example.timetoeat.domain.inquiry.entity.InquiryStatus;
import com.example.timetoeat.domain.inquiry.exception.InquiryErrorCode;
import com.example.timetoeat.domain.inquiry.repository.InquiryRepository;
import com.example.timetoeat.domain.member.entity.MemberEntity;
import com.example.timetoeat.domain.member.repository.MemberJpaRepository;
import com.example.timetoeat.domain.moderation.service.AdminGuard;
import com.example.timetoeat.domain.notification.event.NotificationEvents.InquiryAnswered;
import com.example.timetoeat.global.error.exception.CustomException;
import com.example.timetoeat.global.text.DisplayText;
import lombok.RequiredArgsConstructor;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Sort;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Clock;
import java.time.LocalDateTime;
import java.util.Map;
import java.util.function.Function;
import java.util.stream.Collectors;

/**
 * 관리자 문의 처리(#826). 확인은 URL 규칙(hasRole ADMIN) + AdminGuard(DB 역할).
 * 처음 답했을 때만 회원에게 알린다. 고쳐 쓴 답은 알리지 않는다(같은 문의로 알림이 여러 번 가지 않게).
 */
@Service
@RequiredArgsConstructor
public class AdminInquiryService {

    static final int MAX_PAGE_SIZE = 100;

    private final AdminGuard adminGuard;
    private final InquiryRepository inquiries;
    private final MemberJpaRepository members;
    private final ApplicationEventPublisher events;
    private final Clock clock;

    /** 답변 전(기본)은 먼저 온 것부터, 답변한 것은 최근 답변부터. */
    @Transactional(readOnly = true)
    public Page<AdminInquiryItem> list(Long adminId, InquiryStatus status, int page, int size) {
        adminGuard.requireAdmin(adminId);
        var s = status == null ? InquiryStatus.RECEIVED : status;
        Sort sort = s == InquiryStatus.RECEIVED
                ? Sort.by("createdAt").ascending().and(Sort.by("id").ascending())
                : Sort.by("answeredAt").descending().and(Sort.by("id").descending());
        var rows = inquiries.findByStatus(s, PageRequest.of(Math.max(page, 0), Math.min(Math.max(size, 1), MAX_PAGE_SIZE), sort));
        Map<Long, MemberEntity> byId = members.findAllById(rows.map(i -> i.getMember().getId()).toSet()).stream()
                .collect(Collectors.toMap(MemberEntity::getId, Function.identity()));
        return rows.map(i -> {
            var m = byId.get(i.getMember().getId());
            return new AdminInquiryItem(i.getId(), i.getMember().getId(), m == null ? null : m.getUsername(), i.getCategory(),
                    i.getTitle(), i.getStatus(), i.getCreatedAt(), i.getAnsweredAt());
        });
    }

    @Transactional(readOnly = true)
    public AdminInquiryDetail detail(Long adminId, Long id) {
        adminGuard.requireAdmin(adminId);
        return toDetail(inquiries.findById(id).orElseThrow(AdminInquiryService::notFound));
    }

    @Transactional
    public AdminInquiryDetail answer(Long adminId, Long id, String raw) {
        adminGuard.requireAdmin(adminId);
        String text = clean(raw);
        var inquiry = inquiries.findByIdForUpdate(id).orElseThrow(AdminInquiryService::notFound);
        if (inquiry.answer(text, LocalDateTime.now(clock))) {
            events.publishEvent(new InquiryAnswered(inquiry.getMember().getId(), inquiry.getId(), inquiry.getTitle()));
        }
        inquiries.flush();
        return toDetail(inquiry);
    }

    /** 숨은 문자를 지우고 앞뒤 공백을 뺀 뒤 1~2000자인지 본다. 줄바꿈은 둔다. */
    static String clean(String raw) {
        String s = DisplayText.bio(raw);
        s = s == null ? null : s.strip();
        if (s == null || s.isEmpty() || s.codePointCount(0, s.length()) > Inquiry.ANSWER_MAX) {
            throw new CustomException(InquiryErrorCode.INVALID_INQUIRY_ANSWER);
        }
        return s;
    }

    private AdminInquiryDetail toDetail(Inquiry i) {
        Long memberId = i.getMember().getId();
        String name = members.findById(memberId).map(MemberEntity::getUsername).orElse(null);
        return new AdminInquiryDetail(i.getId(), memberId, name, i.getCategory(), i.getTitle(), i.getContent(),
                i.getReplyEmail(), i.getAppVersion(), i.getStatus(), i.getAnswer(), i.getCreatedAt(), i.getAnsweredAt());
    }

    private static CustomException notFound() {
        return new CustomException(InquiryErrorCode.INQUIRY_NOT_FOUND);
    }
}
