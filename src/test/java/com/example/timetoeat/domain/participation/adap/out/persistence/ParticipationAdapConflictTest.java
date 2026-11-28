package com.example.timetoeat.domain.participation.adap.out.persistence;

import com.example.timetoeat.domain.member.entity.MemberEntity;
import com.example.timetoeat.domain.member.repository.MemberJpaRepository;
import com.example.timetoeat.domain.participation.adap.out.mapper.ParticipationMapper;
import com.example.timetoeat.domain.participation.domain.Participation;
import com.example.timetoeat.domain.post.adap.out.persistence.PostEntity;
import com.example.timetoeat.domain.post.adap.out.persistence.PostRepository;
import com.example.timetoeat.domain.post.domain.vo.member.MemberId;
import com.example.timetoeat.domain.post.domain.vo.post.PostId;
import org.junit.jupiter.api.Test;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.web.server.ResponseStatusException;

import java.util.List;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.*;

/** 참여 유일 제약(uk_participation_post_member)에 걸리면 500 이 아니라 409 "이미 신청한 공고". */
class ParticipationAdapConflictTest {
    @Test
    void uniqueViolationBecomes409() {
        var repo = mock(ParticipationRepository.class);
        var posts = mock(PostRepository.class);
        var members = mock(MemberJpaRepository.class);
        when(repo.findAllByPostId(anyLong())).thenReturn(List.of());
        when(posts.findById(1L)).thenReturn(Optional.of(mock(PostEntity.class)));
        when(members.findById(7L)).thenReturn(Optional.of(MemberEntity.builder().id(7L).build()));
        when(repo.saveAllAndFlush(any())).thenThrow(new DataIntegrityViolationException("Duplicate entry for key 'uk_participation_post_member'"));
        var adap = new ParticipationAdap(repo, mock(ParticipationMapper.class), posts, members);

        var e = assertThrows(ResponseStatusException.class,
                () -> adap.save(Participation.empty(new PostId(1L)).add(new MemberId(7L))));
        assertEquals(409, e.getStatusCode().value());
    }
}
