package com.example.timetoeat.domain.inquiry.service;

import com.example.timetoeat.domain.inquiry.dto.request.CreateInquiryRequest;
import com.example.timetoeat.domain.inquiry.dto.response.InquiryCreatedResponse;
import com.example.timetoeat.domain.inquiry.dto.response.InquiryDetailResponse;
import com.example.timetoeat.domain.inquiry.dto.response.InquirySummaryResponse;
import com.example.timetoeat.domain.inquiry.entity.Inquiry;
import com.example.timetoeat.domain.inquiry.exception.InquiryErrorCode;
import com.example.timetoeat.domain.inquiry.repository.InquiryRepository;
import com.example.timetoeat.domain.member.entity.MemberEntity;
import com.example.timetoeat.global.error.GlobalErrorCode;
import com.example.timetoeat.global.error.exception.CustomException;
import jakarta.persistence.EntityManager;
import lombok.RequiredArgsConstructor;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Pageable;
import org.springframework.data.domain.Sort;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;

import java.time.Clock;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.regex.Pattern;

@Service
@RequiredArgsConstructor
public class InquiryService {

    static final ZoneId SEOUL = ZoneId.of("Asia/Seoul");
    static final int DAILY_LIMIT = 5;
    private static final Pattern EMAIL = Pattern.compile("^[A-Za-z0-9._%+-]+@[A-Za-z0-9-]+(\\.[A-Za-z0-9-]+)*\\.[A-Za-z]{2,}$");

    private final InquiryRepository inquiries;
    private final EntityManager em;
    private final TransactionTemplate tx;
    private final Clock clock;

    /** 새로 만들었으면 created=true(201), 같은 Idempotency-Key 재전송이면 false(200, 같은 id). */
    public record CreateResult(InquiryCreatedResponse body, boolean created) {}

    public CreateResult create(Long meId, String idempotencyKey, CreateInquiryRequest req) {
        Long memberId = requireLogin(meId);
        String key = normalizeKey(idempotencyKey);
        Valid v = validate(req);

        if (key != null) {
            var existing = inquiries.findByMember_IdAndIdempotencyKey(memberId, key);
            if (existing.isPresent()) return new CreateResult(InquiryCreatedResponse.from(existing.get()), false);
        }

        try {
            return tx.execute(status -> {
                // 회원 행 잠금: 같은 회원의 동시 요청(두 번 누름, 하루 한도 경계)을 차례로 처리한다
                if (inquiries.lockMember(memberId).isEmpty()) throw new CustomException(GlobalErrorCode.UNAUTHORIZED);
                if (key != null) {
                    var existing = inquiries.findByMember_IdAndIdempotencyKey(memberId, key);
                    if (existing.isPresent()) return new CreateResult(InquiryCreatedResponse.from(existing.get()), false);
                }
                LocalDate today = LocalDate.now(clock.withZone(SEOUL));
                LocalDateTime start = today.atStartOfDay();
                long todayCount = inquiries.countByMember_IdAndCreatedAtGreaterThanEqualAndCreatedAtLessThan(
                        memberId, start, start.plusDays(1));
                if (todayCount >= DAILY_LIMIT) throw new CustomException(InquiryErrorCode.INQUIRY_DAILY_LIMIT);

                Inquiry saved = inquiries.saveAndFlush(Inquiry.builder()
                        .member(em.getReference(MemberEntity.class, memberId))
                        .category(v.category()).title(v.title()).content(v.content())
                        .replyEmail(v.replyEmail()).appVersion(v.appVersion())
                        .idempotencyKey(key)
                        .build());
                return new CreateResult(InquiryCreatedResponse.from(saved), true);
            });
        } catch (DataIntegrityViolationException e) {
            // 잠금을 거치고도 키가 겹쳤다면 먼저 들어간 행을 돌려준다
            if (key == null) throw e;
            return inquiries.findByMember_IdAndIdempotencyKey(memberId, key)
                    .map(i -> new CreateResult(InquiryCreatedResponse.from(i), false))
                    .orElseThrow(() -> e);
        }
    }

    @Transactional(readOnly = true)
    public Page<InquirySummaryResponse> getMine(Long meId, Pageable pageable) {
        Long memberId = requireLogin(meId);
        var sorted = PageRequest.of(pageable.getPageNumber(), pageable.getPageSize(),
                Sort.by(Sort.Order.desc("createdAt"), Sort.Order.desc("id")));
        return inquiries.findByMember_Id(memberId, sorted).map(InquirySummaryResponse::from);
    }

    @Transactional(readOnly = true)
    public InquiryDetailResponse getDetail(Long meId, Long id) {
        Long memberId = requireLogin(meId);
        // 남의 문의는 있는지도 알리지 않는다(404)
        return inquiries.findByIdAndMember_Id(id, memberId)
                .map(InquiryDetailResponse::from)
                .orElseThrow(() -> new CustomException(InquiryErrorCode.INQUIRY_NOT_FOUND));
    }

    record Valid(com.example.timetoeat.domain.inquiry.entity.InquiryCategory category, String title, String content,
                 String replyEmail, String appVersion) {}

    /** 길이는 앞뒤 공백을 뺀 글자 수(코드 포인트)로 센다. 저장도 뺀 값으로 한다. */
    static Valid validate(CreateInquiryRequest req) {
        if (req == null || req.category() == null) throw new CustomException(InquiryErrorCode.INVALID_INQUIRY_CATEGORY);
        String title = trim(req.title());
        if (title == null || !between(title, 2, 60)) throw new CustomException(InquiryErrorCode.INVALID_INQUIRY_TITLE);
        String content = trim(req.content());
        if (content == null || !between(content, 10, 2000)) throw new CustomException(InquiryErrorCode.INVALID_INQUIRY_CONTENT);
        String email = blankToNull(trim(req.replyEmail()));
        if (email != null && (email.length() > 254 || !EMAIL.matcher(email).matches())) {
            throw new CustomException(InquiryErrorCode.INVALID_INQUIRY_EMAIL);
        }
        String appVersion = blankToNull(trim(req.appVersion()));
        if (appVersion != null && !between(appVersion, 1, 32)) {
            throw new CustomException(InquiryErrorCode.INVALID_INQUIRY_APP_VERSION);
        }
        return new Valid(req.category(), title, content, email, appVersion);
    }

    /** 헤더가 없으면 null. 있으면 1–64자(앞뒤 공백 제외), 아니면 400. */
    static String normalizeKey(String raw) {
        if (raw == null) return null;
        String k = raw.trim();
        if (k.isEmpty() || k.length() > 64) throw new CustomException(InquiryErrorCode.INVALID_IDEMPOTENCY_KEY);
        return k;
    }

    private static Long requireLogin(Long meId) {
        if (meId == null) throw new CustomException(GlobalErrorCode.UNAUTHORIZED);
        return meId;
    }

    private static boolean between(String s, int min, int max) {
        int n = s.codePointCount(0, s.length());
        return n >= min && n <= max;
    }

    private static String trim(String s) {
        return s == null ? null : s.strip();
    }

    private static String blankToNull(String s) {
        return s == null || s.isEmpty() ? null : s;
    }
}
