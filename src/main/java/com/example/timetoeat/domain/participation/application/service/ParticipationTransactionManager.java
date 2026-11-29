package com.example.timetoeat.domain.participation.application.service;

import com.example.timetoeat.domain.participation.application.port.out.LoadParticipation;
import com.example.timetoeat.domain.participation.application.port.out.SaveParticipation;
import com.example.timetoeat.domain.post.application.port.out.LoadPost;
import com.example.timetoeat.domain.post.application.port.out.SavePost;
import com.example.timetoeat.domain.post.application.port.out.PublishPostEvent;
import com.example.timetoeat.domain.post.domain.event.PostCompletedEvent;
import com.example.timetoeat.domain.post.domain.vo.member.MemberId;
import com.example.timetoeat.domain.participation.domain.Participation;
import com.example.timetoeat.domain.post.domain.Post;
import com.example.timetoeat.domain.post.domain.vo.post.PostId;
import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

@Component
@RequiredArgsConstructor
public class ParticipationTransactionManager {

    private final LoadPost loadPost;
    private final LoadParticipation loadParticipation;
    private final SaveParticipation saveParticipation;
    private final SavePost savePost;
    private final PublishPostEvent publishPostEvent;
    private final org.springframework.context.ApplicationEventPublisher events;

    @Transactional
    public boolean apply(MemberId memberId, PostId postId) {
        Post post = loadPost.findForUpdate(postId);
        if (post.getStatus() == com.example.timetoeat.domain.post.domain.Status.OPEN &&
                !post.getExpiredAt().isAfter(java.time.LocalDateTime.now())) {
            var expired = savePost.save(post.expire());
            publishPostEvent.publish(new com.example.timetoeat.domain.post.domain.event.PostExpiredEvent(expired));
            return false;
        }
        if (post.isOwnedBy(memberId)) throw new ResponseStatusException(HttpStatus.FORBIDDEN, "자신의 공고에는 신청할 수 없습니다.");
        Participation participation = loadParticipation.getParticipationByPostId(post.getPostId());


        // "이미"를 넣지 않는다. Client 는 409 문구에 "이미"가 있으면 이미 참여한 것으로 본다(#249)
        if (!post.canApply(participation)) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "마감되었거나 인원이 가득 찬 공고입니다.");
        }
        if (participation.contains(memberId)) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "이미 신청한 공고입니다.");
        }

        Participation newParticipation = participation.add(memberId);
        saveParticipation.save(newParticipation);
        events.publishEvent(new com.example.timetoeat.domain.notification.event.NotificationEvents.AnnouncementJoined( // F25: 커밋 뒤 공고 작성자 알림
                post.getPostId().getId(), post.getMemberId().getId(), memberId.getId(), post.getLocation(),
                newParticipation.getMemberIds().size(), post.getTargetCount(), post.getExpiredAt()));

        if (newParticipation.isFull(post.getTargetCount())) {
            Post closedPost = post.close(com.example.timetoeat.domain.post.domain.CloseReason.FULL);
            Post savedPost = savePost.save(closedPost);
            publishPostEvent.publish(new PostCompletedEvent(savedPost));
        }
        return true;
    }
}
