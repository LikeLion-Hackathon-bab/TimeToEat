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

    @Transactional
    public void saveOnboarding(Long memberId, OnboardingPreferenceRequest req) {
        if (memberId == null) throw new CustomException(PreferenceErrorCode.UNAUTHENTICATED);

        // 화면이 읽은 취향 버전을 보냈으면 서버 값과 비교한다. 회원 행을 잠그고 보므로
        // 두 기기가 같은 버전으로 동시에 저장해도 하나만 통과하고, 나머지는 바뀐 revision을 보고 409가 된다.
        // 잠금을 이 트랜잭션의 첫 읽기로 둔다. 앞에서 일반 SELECT를 하면 MySQL(REPEATABLE READ)이 그때 스냅숏을 잡아
        // 잠금을 얻은 뒤에도 앞 저장이 올린 revision을 못 본다.
        if (req.getExpectedRevision() != null) {
            var locked = memberRepo.findByIdForUpdate(memberId)
                    .orElseThrow(() -> new CustomException(MemberErrorCode.MEMBER_NOT_FOUND));
            if (!locked.isActive()) throw new CustomException(
                locked.getStatus() == com.example.timetoeat.domain.member.entity.MemberStatus.SUSPENDED
                        ? MemberErrorCode.MEMBER_SUSPENDED : MemberErrorCode.MEMBER_WITHDRAWN);
            long current = profileRepo.findById(memberId).map(MemberPreferenceProfile::getRevision).orElse(0L);
            if (current != req.getExpectedRevision()) {
                throw new CustomException(PreferenceErrorCode.PREFERENCE_REVISION_CONFLICT);
            }
        }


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
