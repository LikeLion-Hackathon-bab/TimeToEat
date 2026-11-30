package com.example.timetoeat.domain.preference.service;

import com.example.timetoeat.domain.member.entity.MemberEntity;
import com.example.timetoeat.domain.member.repository.MemberJpaRepository;
import com.example.timetoeat.domain.preference.dto.request.OnboardingPreferenceRequest;
import com.example.timetoeat.domain.preference.entity.MemberCustomFood;
import com.example.timetoeat.domain.preference.entity.MemberPreferenceProfile;
import com.example.timetoeat.domain.preference.entity.PreferenceType;
import com.example.timetoeat.domain.preference.exception.PreferenceErrorCode;
import com.example.timetoeat.domain.preference.repository.FoodCodeRepository;
import com.example.timetoeat.domain.preference.repository.MemberCustomAllergyRepository;
import com.example.timetoeat.domain.preference.repository.MemberCustomFoodRepository;
import com.example.timetoeat.domain.preference.repository.MemberFoodPreferenceRepository;
import com.example.timetoeat.domain.preference.repository.MemberPreferenceProfileRepository;
import com.example.timetoeat.domain.terms.service.AgreementQueryService;
import com.example.timetoeat.global.error.exception.CustomException;
import jakarta.persistence.EntityManager;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.mockito.InOrder;

import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.*;

/** 직접 입력 음식(customLikedFoods·customDislikedFoods) 저장 규칙. */
class PreferenceCommandServiceCustomFoodTest {
    private static final long ME = 7L;

    private final MemberFoodPreferenceRepository prefRepo = mock(MemberFoodPreferenceRepository.class);
    private final FoodCodeRepository foodRepo = mock(FoodCodeRepository.class);
    private final MemberPreferenceProfileRepository profileRepo = mock(MemberPreferenceProfileRepository.class);
    private final MemberCustomAllergyRepository customAllergyRepo = mock(MemberCustomAllergyRepository.class);
    private final MemberCustomFoodRepository customFoodRepo = mock(MemberCustomFoodRepository.class);
    private final MemberJpaRepository memberRepo = mock(MemberJpaRepository.class);
    private final EntityManager em = mock(EntityManager.class);
    private final AgreementQueryService agreements = mock(AgreementQueryService.class);
    private final PreferenceCommandService service = new PreferenceCommandService(
            prefRepo, foodRepo, profileRepo, customAllergyRepo, customFoodRepo, memberRepo, em, agreements);

    @BeforeEach
    void setUp() {
        MemberEntity member = mock(MemberEntity.class);
        when(member.getId()).thenReturn(ME);
        when(memberRepo.findByIdForUpdate(ME)).thenReturn(Optional.of(member));
        when(em.getReference(MemberEntity.class, ME)).thenReturn(member);
        when(foodRepo.findAllById(any())).thenReturn(List.of());
        when(profileRepo.findById(ME)).thenReturn(Optional.of(mock(MemberPreferenceProfile.class)));
        when(customFoodRepo.findByMember_IdAndTypeOrderBySortOrderAscIdAsc(anyLong(), any())).thenReturn(List.of());
    }

    private OnboardingPreferenceRequest req(List<String> customLikes, List<String> customDislikes) {
        return OnboardingPreferenceRequest.builder()
                .customLikedFoods(customLikes)
                .customDislikedFoods(customDislikes)
                .build();
    }

    private List<String> labels(int n) {
        List<String> out = new ArrayList<>();
        for (int i = 1; i <= n; i++) out.add("음식" + i);
        return out;
    }

    private void expectError(PreferenceErrorCode code, OnboardingPreferenceRequest r) {
        var ex = assertThrows(CustomException.class, () -> service.saveOnboarding(ME, r));
        assertEquals(code, ex.getBaseError());
    }

    private List<MemberCustomFood> savedFoods() {
        var captor = ArgumentCaptor.forClass(MemberCustomFood.class);
        verify(customFoodRepo, atLeast(0)).save(captor.capture());
        return captor.getAllValues();
    }

    @Test
    void trimsDeduplicatesAndReplacesInOrder() {
        service.saveOnboarding(ME, req(List.of(" 마라탕 ", "떡볶이", "마라탕", "  "), List.of("고수")));

        verify(customFoodRepo).deleteAllOfMember(ME, PreferenceType.LIKE);
        verify(customFoodRepo).deleteAllOfMember(ME, PreferenceType.DISLIKE);
        var saved = savedFoods();
        assertEquals(List.of("마라탕", "떡볶이", "고수"), saved.stream().map(MemberCustomFood::getLabel).toList());
        assertEquals(List.of(PreferenceType.LIKE, PreferenceType.LIKE, PreferenceType.DISLIKE),
                saved.stream().map(MemberCustomFood::getType).toList());
        assertEquals(List.of(0, 1, 0), saved.stream().map(MemberCustomFood::getSortOrder).toList());
    }

    @Test
    void nullListKeepsStoredRowsOfThatType() {
        service.saveOnboarding(ME, req(null, null));
        verify(customFoodRepo, never()).deleteAllOfMember(anyLong(), any());
        verify(customFoodRepo, never()).save(any());

        service.saveOnboarding(ME, req(List.of("피자"), null));
        verify(customFoodRepo).deleteAllOfMember(ME, PreferenceType.LIKE);
        verify(customFoodRepo, never()).deleteAllOfMember(ME, PreferenceType.DISLIKE);
    }

    @Test
    void emptyListClearsThatType() {
        service.saveOnboarding(ME, req(List.of(), null));
        verify(customFoodRepo).deleteAllOfMember(ME, PreferenceType.LIKE);
        verify(customFoodRepo, never()).save(any());
    }

    @Test
    void tenPerTypeAllowedElevenRejectedBeforeAnyWrite() {
        service.saveOnboarding(ME, req(labels(10), labels(0)));

        reset(customFoodRepo);
        var tooMany = new ArrayList<>(labels(10));
        tooMany.add(" 음식1 "); // 공백만 다른 중복은 하나로 센다
        service.saveOnboarding(ME, req(tooMany, null));

        reset(customFoodRepo, memberRepo, prefRepo);
        expectError(PreferenceErrorCode.TOO_MANY_CUSTOM_FOODS, req(null, labels(11)));
        verifyNoInteractions(customFoodRepo, memberRepo, prefRepo);
    }

    @Test
    void labelLongerThanTwentyRejected() {
        service.saveOnboarding(ME, req(List.of("  " + "가".repeat(20) + "  "), null));

        reset(customFoodRepo, memberRepo, prefRepo);
        expectError(PreferenceErrorCode.CUSTOM_FOOD_TOO_LONG, req(List.of("가".repeat(21)), null));
        verifyNoInteractions(customFoodRepo, memberRepo, prefRepo);
    }

    @Test
    void sameLabelInLikedAndDislikedRejected() {
        expectError(PreferenceErrorCode.DUPLICATED_BETWEEN_LIKE_AND_DISLIKE, req(List.of("피자"), List.of(" 피자 ")));
        verifyNoInteractions(customFoodRepo, prefRepo);
    }

    @Test
    void oneSideOnlyIsCheckedAgainstStoredOtherSide() {
        MemberEntity member = em.getReference(MemberEntity.class, ME);
        when(customFoodRepo.findByMember_IdAndTypeOrderBySortOrderAscIdAsc(ME, PreferenceType.DISLIKE))
                .thenReturn(List.of(new MemberCustomFood(member, PreferenceType.DISLIKE, "피자", 0)));

        expectError(PreferenceErrorCode.DUPLICATED_BETWEEN_LIKE_AND_DISLIKE, req(List.of("피자"), null));
        verify(customFoodRepo, never()).deleteAllOfMember(anyLong(), any());
        verify(customFoodRepo, never()).save(any());
        verify(prefRepo, never()).deleteByMember_IdAndType(anyLong(), any());

        // 반대 칸도 같이 바꾸면 저장된 값과는 비교하지 않는다
        service.saveOnboarding(ME, req(List.of("피자"), List.of("고수")));
    }

    @Test
    void memberRowIsLockedBeforeReadsAndWrites() {
        service.saveOnboarding(ME, req(List.of("피자"), null));
        InOrder order = inOrder(memberRepo, customFoodRepo);
        order.verify(memberRepo).findByIdForUpdate(ME);
        order.verify(customFoodRepo).findByMember_IdAndTypeOrderBySortOrderAscIdAsc(ME, PreferenceType.DISLIKE);
        order.verify(customFoodRepo).deleteAllOfMember(ME, PreferenceType.LIKE);
        order.verify(customFoodRepo).save(any());
    }

    @Test
    void onlyLikeOrDislikeTypesAreAllowedInEntity() {
        assertThrows(IllegalArgumentException.class,
                () -> new MemberCustomFood(null, PreferenceType.ALLERGY, "x", 0));
    }
}
