package com.example.timetoeat.domain.moderation.service;

import com.example.timetoeat.domain.member.entity.MemberStatus;
import com.example.timetoeat.domain.member.repository.MemberJpaRepository;
import com.example.timetoeat.domain.moderation.dto.SuspensionAppealView;
import com.example.timetoeat.domain.moderation.entity.ModerationAction;
import com.example.timetoeat.domain.moderation.entity.ModerationActionType;
import com.example.timetoeat.domain.moderation.entity.SuspensionAppeal;
import com.example.timetoeat.domain.moderation.exception.ModerationErrorCode;
import com.example.timetoeat.domain.moderation.repository.ModerationActionRepository;
import com.example.timetoeat.domain.moderation.repository.SuspensionAppealRepository;
import com.example.timetoeat.domain.report.entity.ReportTargetType;
import com.example.timetoeat.global.error.exception.CustomException;
import com.example.timetoeat.global.text.DisplayText;
import lombok.RequiredArgsConstructor;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Clock;
import java.time.LocalDateTime;
import java.util.Optional;

/**
 * 정지된 회원 쪽 이의 제기. 이의 제기 토큰(JwtProvider.validateAppeal)으로 확인한 회원만 부른다.
 * 정지 한 번(가장 최근 MEMBER_SUSPEND 기록)에 한 번만 보낼 수 있다(db 유일 키).
 */
@Service
@RequiredArgsConstructor
public class SuspensionAppealService {
    /** 정지 기록 없이(DB 에서 직접) 정지된 회원의 정지 번호 */
    static final long NO_ACTION_REF = 0L;

    private final MemberJpaRepository members;
    private final ModerationActionRepository actions;
    private final SuspensionAppealRepository appeals;
    private final Clock clock;

    /** 개인정보 처리방침에 적힌 운영 연락처와 같은 값. 바뀌면 설정 support.contact-email 로 바꾼다. */
    @org.springframework.beans.factory.annotation.Value("${support.contact-email:ysew61@gmail.com}")
    private String contactEmail;

    @Transactional(readOnly = true)
    public SuspensionAppealView view(Long memberId) {
        MemberStatus status = members.findStatusById(memberId).orElse(null);
        if (status != MemberStatus.SUSPENDED) return new SuspensionAppealView(false, null, false, null, contactEmail);
        Optional<ModerationAction> suspension = lastSuspension(memberId);
        long ref = suspension.map(ModerationAction::getId).orElse(NO_ACTION_REF);
        Optional<SuspensionAppeal> appeal = appeals.findByMemberIdAndSuspensionRef(memberId, ref);
        return new SuspensionAppealView(true, suspension.map(ModerationAction::getCreatedAt).orElse(null),
                appeal.isEmpty(), appeal.map(SuspensionAppealView.Appeal::from).orElse(null), contactEmail);
    }

    @Transactional
    public SuspensionAppealView submit(Long memberId, String rawReason) {
        String reason = cleanReason(rawReason);
        MemberStatus status = members.findStatusById(memberId).orElse(null);
        if (status != MemberStatus.SUSPENDED) throw new CustomException(ModerationErrorCode.APPEAL_NOT_SUSPENDED);
        long ref = lastSuspension(memberId).map(ModerationAction::getId).orElse(NO_ACTION_REF);
        if (appeals.findByMemberIdAndSuspensionRef(memberId, ref).isPresent()) {
            throw new CustomException(ModerationErrorCode.APPEAL_ALREADY_SENT);
        }
        try {
            appeals.saveAndFlush(new SuspensionAppeal(memberId, ref, reason, LocalDateTime.now(clock)));
        } catch (DataIntegrityViolationException sameTime) {
            // 두 번 눌러 동시에 온 요청: 유일 키가 하나만 남긴다
            throw new CustomException(ModerationErrorCode.APPEAL_ALREADY_SENT);
        }
        return view(memberId);
    }

    private Optional<ModerationAction> lastSuspension(Long memberId) {
        return actions.findFirstByTargetTypeAndTargetIdAndActionOrderByIdDesc(
                ReportTargetType.MEMBER, memberId, ModerationActionType.MEMBER_SUSPEND);
    }

    /** 숨은 문자·방향 바꾸기 문자를 지우고(줄바꿈은 둠) 앞뒤 공백을 뗀 뒤 10~1000자인지 본다. */
    static String cleanReason(String raw) {
        String s = DisplayText.bio(raw);
        if (s == null) throw new CustomException(ModerationErrorCode.APPEAL_REASON_INVALID);
        s = s.strip();
        int len = s.codePointCount(0, s.length());
        if (len < SuspensionAppeal.REASON_MIN || len > SuspensionAppeal.REASON_MAX) {
            throw new CustomException(ModerationErrorCode.APPEAL_REASON_INVALID);
        }
        return s;
    }
}
