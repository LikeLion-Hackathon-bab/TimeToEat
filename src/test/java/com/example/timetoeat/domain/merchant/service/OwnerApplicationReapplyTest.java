package com.example.timetoeat.domain.merchant.service;

import com.example.timetoeat.domain.member.entity.MemberEntity;
import com.example.timetoeat.domain.member.repository.MemberJpaRepository;
import com.example.timetoeat.domain.merchant.dto.OwnerDtos.ApplyRequest;
import com.example.timetoeat.domain.merchant.entity.Merchant;
import com.example.timetoeat.domain.merchant.entity.MerchantStatus;
import com.example.timetoeat.domain.merchant.entity.OwnerApplication;
import com.example.timetoeat.domain.merchant.repository.MerchantRepository;
import com.example.timetoeat.domain.merchant.repository.MerchantStaffRepository;
import com.example.timetoeat.domain.merchant.repository.OwnerApplicationRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import java.time.LocalDateTime;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

/** 거절 뒤 다시 신청하면 가게 줄은 다시 쓰고 신청 줄만 늘린다(#817) */
class OwnerApplicationReapplyTest {

    private static final long ME = 42L;
    private static final String KEY = "owner-docs/42/2026-12-21/0f0e0d0c-0b0a-4909-8807-060504030201.jpg";

    private final MemberJpaRepository members = mock(MemberJpaRepository.class);
    private final MerchantRepository merchants = mock(MerchantRepository.class);
    private final MerchantStaffRepository staffs = mock(MerchantStaffRepository.class);
    private final OwnerApplicationRepository applications = mock(OwnerApplicationRepository.class);
    private final BusinessStatusChecker checker = mock(BusinessStatusChecker.class);
    private OwnerApplicationService service;

    @BeforeEach
    void setUp() {
        service = new OwnerApplicationService(members, merchants, staffs, applications,
                new BusinessNumber("test-secret-test-secret-test-secret"), checker, mock(OwnerAccess.class));
        when(members.findByIdForUpdate(ME)).thenReturn(Optional.of(mock(MemberEntity.class)));
        when(staffs.findByMemberId(ME)).thenReturn(Optional.empty());
        when(merchants.save(any())).thenAnswer(i -> i.getArgument(0));
        when(applications.save(any())).thenAnswer(i -> i.getArgument(0));
    }

    private static ApplyRequest request(String name) {
        return new ApplyRequest(name, "서울 마포구 2", "02-765-4321", null, "220-81-23455", KEY, true);
    }

    private static OwnerApplication decided(Merchant m, boolean approve) {
        OwnerApplication a = new OwnerApplication(ME, m, "h", "3455", KEY, "UNCHECKED", "v");
        if (approve) m.approve(1L, LocalDateTime.of(2026, 12, 20, 10, 0));
        else m.reject();
        a.decide(approve, approve ? null : "등록증이 흐려요", 1L, LocalDateTime.of(2026, 12, 20, 10, 0));
        return a;
    }

    @Test
    void 거절된_뒤_다시_신청하면_같은_가게_줄을_다시_쓴다() {
        Merchant old = Merchant.applied("정가네", "서울 마포구 1", "02-123-4567", null, null);
        OwnerApplication rejected = decided(old, false);
        when(applications.findLatestByMemberId(ME)).thenReturn(Optional.of(rejected));

        service.apply(ME, request("정가네 본점"));

        verify(merchants, never()).save(any());
        ArgumentCaptor<OwnerApplication> saved = ArgumentCaptor.forClass(OwnerApplication.class);
        verify(applications).save(saved.capture());
        assertSame(old, saved.getValue().getMerchant());
        assertTrue(saved.getValue().isPending());
        assertEquals(MerchantStatus.PENDING, old.getStatus());
        assertEquals("정가네 본점", old.getName());
        // 지난 신청과 거절 이유는 그대로 남는다
        assertEquals("등록증이 흐려요", rejected.getDecisionReason());
    }

    @Test
    void 처음_신청하면_새_가게_줄을_만든다() {
        when(applications.findLatestByMemberId(ME)).thenReturn(Optional.empty());

        service.apply(ME, request("새가게"));

        verify(merchants).save(any(Merchant.class));
    }

    @Test
    void 승인_뒤_정지된_가게는_다시_쓰지_않는다() {
        // 정지된 사장님은 직원 연결이 없어진 경우만 여기까지 온다
        Merchant old = Merchant.applied("정가네", null, null, null, null);
        OwnerApplication approved = decided(old, true);
        old.suspend();
        when(applications.findLatestByMemberId(ME)).thenReturn(Optional.of(approved));

        service.apply(ME, request("정가네"));

        verify(merchants).save(any(Merchant.class));
        assertEquals(MerchantStatus.SUSPENDED, old.getStatus());
    }
}
