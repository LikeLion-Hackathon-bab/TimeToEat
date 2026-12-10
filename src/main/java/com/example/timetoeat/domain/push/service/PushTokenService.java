package com.example.timetoeat.domain.push.service;

import com.example.timetoeat.domain.member.repository.MemberJpaRepository;
import com.example.timetoeat.domain.push.repository.PushTokenRepository;
import jakarta.persistence.EntityNotFoundException;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;

/** 기기·브라우저의 FCM 푸시 토큰 등록·해제. */
@Service
@RequiredArgsConstructor
public class PushTokenService {

    /** 회원당 기기·브라우저 수만큼만 둔다(보안 재검토 N2). */
    public static final int MAX_TOKENS_PER_MEMBER = 10;

    private final PushTokenRepository tokens;
    private final MemberJpaRepository members;

    @Transactional
    public void register(Long memberId, String token, String platform) {
        // 같은 회원의 등록은 회원 행 잠금으로 한 줄로 세운다. 동시에 N개를 올려도 아래 상한 정리가 앞 등록을 모두 본다(#401).
        members.findByIdForUpdate(memberId)
                .orElseThrow(() -> new EntityNotFoundException("회원을 찾을 수 없습니다. ID: " + memberId));
        // 읽고 나서 넣으면 같은 토큰 동시 등록(다른 계정 포함)이 유일 키 충돌로 500 이었다. 한 문장으로 넣거나 옮긴다.
        tokens.upsert(memberId, token, platform, LocalDateTime.now());
        // 상한을 넘으면 가장 오래된 것부터 지운다. 상한이 없으면 임의 토큰 수천 개를 올려 알림 한 번에
        // FCM 호출 수천 번으로 알림 소비자를 묶을 수 있었다.
        var mine = tokens.findByMemberIdOrderByUpdatedAtDescIdDesc(memberId);
        if (mine.size() > MAX_TOKENS_PER_MEMBER) {
            tokens.deleteAllInBatch(mine.subList(MAX_TOKENS_PER_MEMBER, mine.size()));
        }
    }

    @Transactional
    public void unregister(Long memberId, String token) {
        tokens.deleteByMemberIdAndToken(memberId, token);
    }
}
