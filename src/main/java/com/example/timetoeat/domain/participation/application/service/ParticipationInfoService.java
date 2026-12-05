package com.example.timetoeat.domain.participation.application.service;

import com.example.timetoeat.domain.member.entity.MemberEntity;
import com.example.timetoeat.domain.member.repository.MemberJpaRepository;
import com.example.timetoeat.domain.participation.adap.in.dto.ParticipationSocketDto;
import com.example.timetoeat.domain.post.domain.vo.member.MemberId;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

@Service
@RequiredArgsConstructor
public class ParticipationInfoService {
    private final MemberJpaRepository memberJpaRepository;

    /** 참여자 이름·사진. 전에는 회원마다 findById(연결도 따로) 했다. 이제 한 번에 읽고 넘긴 순서대로 돌려준다. 없는 회원이 있으면 전처럼 예외. */
    public List<ParticipationSocketDto> getParticipations(Set<MemberId> memberIds) {
        List<Long> ids = memberIds.stream().map(MemberId::getId).toList();
        if (ids.isEmpty()) return List.of();
        Map<Long, MemberEntity> byId = new HashMap<>();
        for (MemberEntity m : memberJpaRepository.findAllById(ids)) byId.put(m.getId(), m);
        return ids.stream()
                .map(id -> {
                    MemberEntity memberEntity = byId.get(id);
                    if (memberEntity == null) throw new IllegalStateException("회원을 찾을 수 없습니다.");
                    return new ParticipationSocketDto(
                            String.valueOf(memberEntity.getId()),
                            memberEntity.getUsername(),
                            memberEntity.getProfileImageUrl()
                    );
                })
                .toList();
    }
}
