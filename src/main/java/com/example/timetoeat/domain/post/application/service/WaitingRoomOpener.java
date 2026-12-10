package com.example.timetoeat.domain.post.application.service;

import com.example.timetoeat.domain.participation.application.port.out.LoadParticipation;
import com.example.timetoeat.domain.participation.application.service.ParticipationInfoService;
import com.example.timetoeat.domain.participation.domain.Participation;
import com.example.timetoeat.domain.post.domain.Post;
import com.example.timetoeat.domain.post.domain.vo.member.MemberId;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

import java.util.LinkedHashSet;
import java.util.Set;

/**
 * 모집이 끝난 공고의 대기실을 Socket 에 만든다. 마감·인원 참·만료 이벤트 핸들러가 같이 쓴다.
 * 명단은 참여자 다음에 작성자를 넣고, 사람 정보와 최근 메뉴를 함께 보낸다.
 */
@Component
@RequiredArgsConstructor
public class WaitingRoomOpener {
    private final LoadParticipation loadParticipation;
    private final ParticipationInfoService participationInfoService;
    private final RecentMenuService recentMenuService;
    private final MatchingPostService matchingPostService;
    private final PostParsingService postParsingService;

    /** 참여자가 없어도 작성자만으로 방을 만든다(마감·인원 참은 참여자가 있어야 생긴다). */
    public void open(Post post) {
        send(post, loadParticipation.getParticipationByPostId(post.getPostId()));
    }

    /** 참여자가 없으면 방을 만들지 않는다(만료). */
    public void openIfAnyoneJoined(Post post) {
        Participation participation = loadParticipation.getParticipationByPostId(post.getPostId());
        if (participation.getMemberIds().isEmpty()) return;
        send(post, participation);
    }

    private void send(Post post, Participation participation) {
        Set<MemberId> memberIds = new LinkedHashSet<>(participation.getMemberIds());
        memberIds.add(post.getMemberId());
        matchingPostService.sendAnnouncement(post.getPostId(), postParsingService.getPostDetails(post),
                participationInfoService.getParticipations(memberIds), recentMenuService.getRecentMenus(memberIds));
    }
}
