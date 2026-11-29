package com.example.timetoeat.domain.terms;

import com.example.timetoeat.domain.member.entity.MemberEntity;
import com.example.timetoeat.domain.member.repository.MemberJpaRepository;
import com.example.timetoeat.domain.preference.service.PreferenceCommandService;
import com.example.timetoeat.domain.terms.dto.request.AgreementRequest;
import com.example.timetoeat.domain.terms.entity.MemberAgreement;
import com.example.timetoeat.domain.terms.entity.TermsType;
import com.example.timetoeat.domain.terms.repository.MemberAgreementRepository;
import com.example.timetoeat.domain.terms.service.AgreementCommandService;
import com.example.timetoeat.domain.terms.service.AgreementQueryService;
import com.example.timetoeat.global.error.exception.CustomException;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.test.util.ReflectionTestUtils;

import java.time.Clock;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.*;

/** 동의 저장 규칙: 필수 항목, 버전, 철회, 같은 값 다시 보내기, 알레르기 철회. */
class AgreementCommandServiceTest {
    private static final long ME = 1L;
    private static final String V = TermsType.SERVICE.getVersion();

    private final MemberAgreementRepository repo = mock(MemberAgreementRepository.class);
    private final MemberJpaRepository members = mock(MemberJpaRepository.class);
    private final PreferenceCommandService prefs = mock(PreferenceCommandService.class);
    private final AgreementQueryService query = new AgreementQueryService(repo);
    private final Clock clock = Clock.fixed(Instant.parse("2026-11-29T12:00:00Z"), ZoneId.of("Asia/Seoul"));
    private final AgreementCommandService service = new AgreementCommandService(repo, members, query, prefs, clock);
    private final MemberEntity member = MemberEntity.builder().id(ME).username("나").email("me@qa.test").build();
    /** 저장된 줄(마지막 줄이 지금 상태) */
    private final List<MemberAgreement> rows = new ArrayList<>();

    @BeforeEach
    void setUp() {
        ReflectionTestUtils.setField(query, "enforce", true);
        when(members.findByIdForUpdate(ME)).thenReturn(Optional.of(member));
        when(repo.findLatestOfMember(anyLong())).thenAnswer(inv -> {
            var latest = new java.util.LinkedHashMap<TermsType, MemberAgreement>();
            rows.forEach(r -> latest.put(r.getTermsType(), r));
            return new ArrayList<>(latest.values());
        });
        when(repo.save(any())).thenAnswer(inv -> {
            rows.add(inv.getArgument(0));
            return inv.getArgument(0);
        });
    }

    private static AgreementRequest.Item item(TermsType t, boolean agreed) {
        return new AgreementRequest.Item(t, t.getVersion(), agreed);
    }

    private static AgreementRequest req(AgreementRequest.Item... items) {
        return new AgreementRequest(List.of(items));
    }

    private AgreementRequest requiredOnly(AgreementRequest.Item... optional) {
        var list = new ArrayList<>(List.of(item(TermsType.AGE_14, true), item(TermsType.SERVICE, true),
                item(TermsType.PRIVACY, true)));
        list.addAll(List.of(optional));
        return new AgreementRequest(list);
    }

    private static String code(Runnable r) {
        var e = assertThrows(CustomException.class, r::run);
        return e.getBaseError().getCode();
    }

    @Test
    void requiredOnlyIsEnoughAndOptionalRefusalIsKept() {
        var status = service.record(ME, requiredOnly(item(TermsType.MARKETING, false)));
        assertTrue(status.allRequiredAgreed());
        assertEquals(4, rows.size());
        var marketing = status.items().stream().filter(i -> i.type().equals("MARKETING")).findFirst().orElseThrow();
        assertFalse(marketing.agreed());
        assertEquals(LocalDateTime.of(2026, 11, 29, 21, 0), marketing.changedAt());
    }

    @Test
    void missingRequiredSavesNothing() {
        assertEquals("REQUIRED_TERMS_NOT_AGREED",
                code(() -> service.record(ME, req(item(TermsType.SERVICE, true), item(TermsType.PRIVACY, true)))));
        assertTrue(rows.isEmpty());
    }

    @Test
    void requiredCannotBeWithdrawnAndVersionMustMatch() {
        service.record(ME, requiredOnly());
        assertEquals("REQUIRED_TERMS_CANNOT_WITHDRAW", code(() -> service.record(ME, req(item(TermsType.SERVICE, false)))));
        assertEquals("TERMS_VERSION_MISMATCH",
                code(() -> service.record(ME, req(new AgreementRequest.Item(TermsType.MARKETING, "2020-01-01", true)))));
        assertEquals("NOT_CONSENT_TERMS", code(() -> service.record(ME, req(item(TermsType.PRIVACY_POLICY, true)))));
        assertEquals("DUPLICATED_TERMS",
                code(() -> service.record(ME, req(item(TermsType.MARKETING, true), item(TermsType.MARKETING, false)))));
        assertEquals(3, rows.size());
    }

    @Test
    void sameValueTwiceWritesOneRow() {
        service.record(ME, requiredOnly(item(TermsType.MARKETING, true)));
        service.record(ME, requiredOnly(item(TermsType.MARKETING, true)));
        assertEquals(4, rows.size());
        // 철회는 새 줄
        service.record(ME, req(item(TermsType.MARKETING, false)));
        assertEquals(5, rows.size());
        assertFalse(query.isAgreed(ME, TermsType.MARKETING));
    }

    @Test
    void optionalWithdrawalNeverNeedsRequiredTerms() {
        // 동의 기록이 없는 기존 회원도, 약관이 바뀐 회원도 선택 항목 철회는 바로 된다
        var status = service.record(ME, req(item(TermsType.ALLERGY, false), item(TermsType.MARKETING, false)));
        assertFalse(status.allRequiredAgreed());
        assertEquals(2, rows.size());
        verify(prefs).clearAllergies(ME);
        // 선택 항목 동의는 필수가 있어야 한다
        assertEquals("REQUIRED_TERMS_NOT_AGREED", code(() -> service.record(ME, req(item(TermsType.MARKETING, true)))));
    }

    @Test
    void oldVersionCountsAsNotAgreed() {
        rows.add(new MemberAgreement(member, TermsType.SERVICE, "2025-01-01", true, LocalDateTime.now()));
        rows.add(new MemberAgreement(member, TermsType.AGE_14, V, true, LocalDateTime.now()));
        rows.add(new MemberAgreement(member, TermsType.PRIVACY, V, true, LocalDateTime.now()));
        assertFalse(query.status(ME).allRequiredAgreed());
        assertEquals("REQUIRED_TERMS_NOT_AGREED", code(() -> query.requireRequiredAgreed(ME)));
        // 새 버전 이용약관만 보내면 된다
        assertTrue(service.record(ME, req(item(TermsType.SERVICE, true))).allRequiredAgreed());
    }

    @Test
    void withdrawingAllergyClearsStoredAllergies() {
        service.record(ME, requiredOnly(item(TermsType.ALLERGY, true)));
        verify(prefs, never()).clearAllergies(anyLong());
        service.record(ME, req(item(TermsType.ALLERGY, false)));
        verify(prefs).clearAllergies(ME);
        assertEquals("ALLERGY_CONSENT_REQUIRED", code(() -> query.requireAllergyConsent(ME)));
    }

    @Test
    void enforcementCanBeTurnedOffForStagedDeploy() {
        ReflectionTestUtils.setField(query, "enforce", false);
        assertDoesNotThrow(() -> query.requireRequiredAgreed(ME));
        assertDoesNotThrow(() -> query.requireAllergyConsent(ME));
    }
}
