package com.example.timetoeat.domain.preference.service;

import com.example.timetoeat.domain.member.entity.MemberEntity;
import com.example.timetoeat.domain.member.exception.MemberErrorCode;
import com.example.timetoeat.domain.member.repository.MemberJpaRepository;
import com.example.timetoeat.domain.preference.dto.request.OnboardingPreferenceRequest;
import com.example.timetoeat.domain.preference.entity.FoodCode;
import com.example.timetoeat.domain.preference.entity.MemberCustomAllergy;
import com.example.timetoeat.domain.preference.entity.MemberFoodPreference;
import com.example.timetoeat.domain.preference.entity.MemberPreferenceProfile;
import com.example.timetoeat.domain.preference.entity.PreferenceType;
import com.example.timetoeat.domain.preference.exception.PreferenceErrorCode;
import com.example.timetoeat.domain.preference.repository.FoodCodeRepository;
import com.example.timetoeat.domain.preference.repository.MemberCustomAllergyRepository;
import com.example.timetoeat.domain.preference.repository.MemberFoodPreferenceRepository;
import com.example.timetoeat.domain.preference.repository.MemberPreferenceProfileRepository;
import com.example.timetoeat.domain.terms.service.AgreementQueryService;
import com.example.timetoeat.global.error.exception.CustomException;
import jakarta.persistence.EntityManager;
import jakarta.persistence.EntityNotFoundException;
import org.springframework.transaction.annotation.Transactional;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.util.CollectionUtils;

import java.util.*;
import java.util.stream.Collectors;

@Service
@RequiredArgsConstructor
public class PreferenceCommandService {

    private final MemberFoodPreferenceRepository prefRepo;
    private final FoodCodeRepository foodRepo;
    private final MemberPreferenceProfileRepository profileRepo;
    private final MemberCustomAllergyRepository customAllergyRepo;
    private final MemberJpaRepository memberRepo;
    private final EntityManager em;
    private final AgreementQueryService agreementQueryService;

    @Transactional
    public void saveOnboarding(Long memberId, OnboardingPreferenceRequest req) {
        if (memberId == null) throw new CustomException(PreferenceErrorCode.UNAUTHENTICATED);

        List<String> likes = dedup(req.getLikedCodes());
        List<String> dislikes = dedup(req.getDislikedCodes());
        List<String> allergies = dedup(req.getAllergyCodes());
        List<String> customAllergies = dedup(req.getCustomAllergyLabels());
        if (customAllergies.size() > MemberCustomAllergy.MAX_COUNT) {
            throw new CustomException(PreferenceErrorCode.TOO_MANY_CUSTOM_ALLERGIES);
        }
        if (customAllergies.stream().anyMatch(l -> l.length() > MemberCustomAllergy.MAX_LENGTH)) {
            throw new CustomException(PreferenceErrorCode.CUSTOM_ALLERGY_TOO_LONG);
        }


        // 알레르기는 건강 정보라 따로 동의한 회원만 저장한다(개인정보 보호법 제23조).
        if (!allergies.isEmpty() || !customAllergies.isEmpty()) {
            // 동의 철회와 줄을 세운다(회원 행 잠금). 가입 저장에서 이미 잠갔으면 같은 트랜잭션이라 그대로 지나간다.
            em.find(MemberEntity.class, memberId, jakarta.persistence.LockModeType.PESSIMISTIC_WRITE);
            agreementQueryService.requireAllergyConsent(memberId);
        }

        // 같은 코드(음식)를 선호/비선호로 동시 선택 금지
        Set<String> overlap = new HashSet<>(likes);
        overlap.retainAll(dislikes);
        if (!overlap.isEmpty()) {
            throw new CustomException(PreferenceErrorCode.DUPLICATED_BETWEEN_LIKE_AND_DISLIKE);
        }

        // 취향은 "지우고 다시 넣기"라, 같은 회원의 저장이 겹치면 같은 행을 두 번 넣어 500 이 났다(#303).
        // 회원 행을 먼저 잠가 한 줄로 세운다. 아래 조회들보다 앞에 있어야 한다.
        memberRepo.findByIdForUpdate(memberId)
                .orElseThrow(() -> new CustomException(MemberErrorCode.MEMBER_NOT_FOUND));

        // 존재하는 코드인지 검증
        Set<String> all = new HashSet<>();
        all.addAll(likes); all.addAll(dislikes); all.addAll(allergies);
        Map<String, FoodCode> codeMap = foodRepo.findAllById(all).stream()
                .collect(Collectors.toMap(FoodCode::getCode, f -> f));
        if (codeMap.size() != all.size()) {
            throw new CustomException(PreferenceErrorCode.CODE_NOT_FOUND);
        }

        MemberEntity memberRef = em.getReference(MemberEntity.class, memberId);
        replace(memberRef, PreferenceType.LIKE, likes, codeMap);
        replace(memberRef, PreferenceType.DISLIKE, dislikes, codeMap);
        replace(memberRef, PreferenceType.ALLERGY, allergies, codeMap);
        // 직접 입력 알레르기도 다른 목록과 같이 통째로 교체한다(없으면 비움).
        customAllergyRepo.deleteAllOfMember(memberId);
        for (int i = 0; i < customAllergies.size(); i++) {
            customAllergyRepo.save(new MemberCustomAllergy(memberRef, customAllergies.get(i), i));
        }

        MemberPreferenceProfile profile = profileRepo.findById(memberId)
                .orElseGet(() -> profileRepo.save(MemberPreferenceProfile.create(memberRef)));
        profile.bumpRevision();
        profileRepo.save(profile);
    }

    /** 알레르기 동의를 철회하면 저장된 알레르기(고른 성분·직접 입력)를 지운다. 좋아요·싫어요는 그대로. */
    @Transactional
    public void clearAllergies(Long memberId) {
        prefRepo.deleteByMember_IdAndType(memberId, PreferenceType.ALLERGY);
        customAllergyRepo.deleteAllOfMember(memberId);
        em.flush();
        profileRepo.findById(memberId).ifPresent(profile -> {
            profile.bumpRevision();
            profileRepo.save(profile);
        });
    }

    private void replace(MemberEntity member, PreferenceType type, List<String> codes, Map<String, FoodCode> map) {
        prefRepo.deleteByMember_IdAndType(member.getId(), type);
        // 파생 delete는 엔티티를 지우기만 하고 flush 때 insert가 먼저 실행된다.
        // 같은 코드를 다시 저장하면 uk_member_food_type 중복(500)이 나므로 여기서 먼저 반영한다.
        em.flush();
        if (codes.isEmpty()) return;

        List<MemberFoodPreference> batch = new ArrayList<>(codes.size());
        for (String c : codes) {
            FoodCode food = map.get(c);
            if (food == null) throw new EntityNotFoundException("food_code not found: " + c);
            batch.add(MemberFoodPreference.builder()
                    .member(member)
                    .foodCode(food)
                    .type(type)
                    .build());
        }
        prefRepo.saveAll(batch);
    }

    private List<String> dedup(List<String> list) {
        if (CollectionUtils.isEmpty(list)) return List.of();
        return list.stream().filter(Objects::nonNull).map(String::trim)
                .filter(s -> !s.isEmpty()).distinct().toList();
    }
}
