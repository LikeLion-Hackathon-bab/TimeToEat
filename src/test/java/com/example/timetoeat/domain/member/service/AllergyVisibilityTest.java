package com.example.timetoeat.domain.member.service;

import com.example.timetoeat.domain.friend.service.FriendDirectory;
import com.example.timetoeat.domain.invitation.adap.out.persistence.InvitationRepository;
import com.example.timetoeat.domain.participation.adap.out.persistence.ParticipationRepository;
import com.example.timetoeat.domain.terms.entity.TermsType;
import com.example.timetoeat.domain.terms.service.AgreementQueryService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.*;

/** 알레르기 공개 범위: 본인·친구·같은 초대·같은 공고만. */
class AllergyVisibilityTest {
    private final FriendDirectory friends = mock(FriendDirectory.class);
    private final InvitationRepository invitations = mock(InvitationRepository.class);
    private final ParticipationRepository participations = mock(ParticipationRepository.class);
    private final AgreementQueryService agreements = mock(AgreementQueryService.class);
    private final AllergyVisibility policy = new AllergyVisibility(friends, invitations, participations,
            org.mockito.Mockito.mock(com.example.timetoeat.domain.invitation.group.GroupInvitationStore.class), agreements);

    @BeforeEach
    void consented() {
        when(agreements.isAgreed(anyLong(), eq(TermsType.ALLERGY))).thenReturn(true);
    }

    @Test
    void withoutAllergyConsentOnlySelfSees() {
        when(agreements.isAgreed(2L, TermsType.ALLERGY)).thenReturn(false);
        when(friends.friendIdsOf(1L)).thenReturn(List.of(2L));
        assertFalse(policy.canSee(1L, 2L));
        assertTrue(policy.canSee(2L, 2L));
    }

    @Test
    void selfAlwaysSeesWithoutQueries() {
        assertTrue(policy.canSee(5L, 5L));
        verifyNoInteractions(friends, invitations, participations);
    }

    @Test
    void strangerIsHidden() {
        when(friends.friendIdsOf(1L)).thenReturn(List.of(7L));
        assertFalse(policy.canSee(1L, 2L));
    }

    @Test
    void friendInvitationOrSharedPostIsVisible() {
        when(friends.friendIdsOf(1L)).thenReturn(List.of(2L));
        assertTrue(policy.canSee(1L, 2L));

        when(friends.friendIdsOf(3L)).thenReturn(List.of());
        when(invitations.existsActiveBetween(3L, 2L)).thenReturn(true);
        assertTrue(policy.canSee(3L, 2L));

        when(friends.friendIdsOf(4L)).thenReturn(List.of());
        when(participations.sharesPost(4L, 2L)).thenReturn(true);
        assertTrue(policy.canSee(4L, 2L));
    }

    @Test
    void missingViewerIsHidden() {
        assertFalse(policy.canSee(null, 2L));
    }
}
