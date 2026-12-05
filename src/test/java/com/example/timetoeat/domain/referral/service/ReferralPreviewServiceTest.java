package com.example.timetoeat.domain.referral.service;

import com.example.timetoeat.domain.member.entity.MemberEntity;
import com.example.timetoeat.domain.member.entity.MemberStatus;
import com.example.timetoeat.domain.referral.entity.ReferralCode;
import com.example.timetoeat.domain.referral.exception.ReferralErrorCode;
import com.example.timetoeat.domain.referral.repository.ReferralCodeRepository;
import com.example.timetoeat.global.error.exception.CustomException;
import org.junit.jupiter.api.Test;

import java.time.*;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.*;

/** A-08: 초대 링크 도착 화면용 미리보기. 닉네임과 상태만, 탈퇴한 사람·이상한 코드는 없는 코드. */
class ReferralPreviewServiceTest {
    private static final ZoneId KST = ZoneId.of("Asia/Seoul");
    private static final LocalDateTime NOW = LocalDateTime.of(2026, 12, 5, 12, 0);
    private final ReferralCodeRepository repo = mock(ReferralCodeRepository.class);
    private final ReferralPreviewService service =
            new ReferralPreviewService(repo, Clock.fixed(NOW.atZone(KST).toInstant(), KST));

    private ReferralCode code(MemberStatus inviterStatus, LocalDateTime expiresAt, boolean used) {
        MemberEntity inviter = mock(MemberEntity.class);
        when(inviter.getStatus()).thenReturn(inviterStatus);
        when(inviter.getUsername()).thenReturn("김서윤");
        ReferralCode r = mock(ReferralCode.class);
        when(r.getInviter()).thenReturn(inviter);
        when(r.isUsed()).thenReturn(used);
        when(r.isExpired(any(LocalDateTime.class))).thenAnswer(a -> ((LocalDateTime) a.getArgument(0)).isAfter(expiresAt));
        return r;
    }

    private static <T> T any(Class<T> type) { return org.mockito.ArgumentMatchers.any(type); }

    @Test
    void 쓸_수_있는_코드는_초대한_사람_닉네임과_VALID() {
        var r = code(MemberStatus.ACTIVE, NOW.plusDays(3), false);
        when(repo.findByCode("ABCD2345EF")).thenReturn(Optional.of(r));

        var res = service.preview(" abcd2345ef ");

        assertThat(res.inviterName()).isEqualTo("김서윤");
        assertThat(res.status()).isEqualTo("VALID");
    }

    @Test
    void 쓴_코드와_지난_코드는_상태로_알린다() {
        var used = code(MemberStatus.ACTIVE, NOW.plusDays(3), true);
        var old = code(MemberStatus.ACTIVE, NOW.minusMinutes(1), false);
        when(repo.findByCode("USED234567")).thenReturn(Optional.of(used));
        when(repo.findByCode("OLD2345678")).thenReturn(Optional.of(old));

        assertThat(service.preview("USED234567").status()).isEqualTo("USED");
        assertThat(service.preview("OLD2345678").status()).isEqualTo("EXPIRED");
    }

    @Test
    void 탈퇴한_사람의_코드는_없는_코드와_같다() {
        var gone = code(MemberStatus.WITHDRAWN, NOW.plusDays(3), false);
        when(repo.findByCode("GONE234567")).thenReturn(Optional.of(gone));

        var e = assertThrows(CustomException.class, () -> service.preview("GONE234567"));
        assertThat(e.getBaseError()).isEqualTo(ReferralErrorCode.CODE_NOT_FOUND);
    }

    @Test
    void 모양이_다른_코드는_DB를_보지_않고_없는_코드() {
        for (String bad : new String[]{null, "", "a%", "ABC", "X".repeat(17), "가나다라"}) {
            var e = assertThrows(CustomException.class, () -> service.preview(bad));
            assertThat(e.getBaseError()).isEqualTo(ReferralErrorCode.CODE_NOT_FOUND);
        }
        verify(repo, never()).findByCode(anyString());
    }
}
