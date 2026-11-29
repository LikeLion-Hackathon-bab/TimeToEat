package com.example.timetoeat.domain.preference.service;

import com.example.timetoeat.domain.preference.repository.MemberCustomAllergyRepository;
import com.example.timetoeat.domain.preference.repository.MemberFoodPreferenceRepository;
import com.example.timetoeat.global.util.Sha256;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

import java.util.ArrayList;
import java.util.Collection;
import java.util.List;

/**
 * 취향 revision: 선호·비선호·알레르기·직접 입력 알레르기 행의 해시. 취향을 바꾸면 값이 바뀌어
 * 같은 조건의 추천 캐시(#356)가 바로 무효가 된다. 행 순서와 무관하다.
 */
@Component
@RequiredArgsConstructor
public class PreferenceRevision {

    private final MemberFoodPreferenceRepository preferences;
    private final MemberCustomAllergyRepository customAllergies;

    @Transactional(readOnly = true)
    public String of(Long memberId) {
        List<String> rows = new ArrayList<>(preferences.findTypeCodesByMemberId(memberId));
        customAllergies.findLabelsByMemberId(memberId).forEach(l -> rows.add("CUSTOM:" + l));
        return hash(rows);
    }

    static String hash(Collection<String> rows) {
        return Sha256.hex(String.join("\n", rows.stream().sorted().toList()));
    }
}
