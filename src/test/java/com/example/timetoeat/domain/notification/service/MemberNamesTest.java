package com.example.timetoeat.domain.notification.service;

import com.example.timetoeat.domain.member.entity.MemberEntity;
import com.example.timetoeat.domain.member.repository.MemberJpaRepository;
import org.junit.jupiter.api.Test;

import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.*;

class MemberNamesTest {

    private final MemberJpaRepository members = mock(MemberJpaRepository.class);
    private final MemberNames names = new MemberNames(members);

    @Test
    void 이름이_있으면_그대로() {
        when(members.findById(1L)).thenReturn(Optional.of(MemberEntity.builder().id(1L).username("가람").build()));
        assertThat(names.of(1L)).isEqualTo("가람");
    }

    @Test
    void 회원이_없거나_이름이_비었으면_친구() {
        when(members.findById(2L)).thenReturn(Optional.empty());
        when(members.findById(3L)).thenReturn(Optional.of(MemberEntity.builder().id(3L).username(" ").build()));
        when(members.findById(4L)).thenReturn(Optional.of(MemberEntity.builder().id(4L).username(null).build()));
        assertThat(names.of(2L)).isEqualTo("친구");
        assertThat(names.of(3L)).isEqualTo("친구");
        assertThat(names.of(4L)).isEqualTo("친구");
    }

    @Test
    void id_가_없으면_조회하지_않고_친구() {
        assertThat(names.of(null)).isEqualTo("친구");
        verifyNoInteractions(members);
    }
}
