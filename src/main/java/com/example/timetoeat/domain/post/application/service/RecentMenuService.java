package com.example.timetoeat.domain.post.application.service;

import com.example.timetoeat.domain.article.dto.response.RecentMealsResponse;
import com.example.timetoeat.domain.article.service.ArticleMealQueryService;
import com.example.timetoeat.domain.article.service.MenuName;
import com.example.timetoeat.domain.post.adap.in.dto.MenuItemDto;
import com.example.timetoeat.domain.post.adap.in.dto.RecentMenuDto;
import com.example.timetoeat.domain.post.domain.vo.member.MemberId;
import com.example.timetoeat.domain.preference.entity.MemberCustomAllergy;
import com.example.timetoeat.domain.preference.entity.MemberCustomFood;
import com.example.timetoeat.domain.preference.entity.PreferenceType;
import com.example.timetoeat.domain.preference.repository.MemberCustomAllergyRepository;
import com.example.timetoeat.domain.preference.repository.MemberCustomFoodRepository;
import com.example.timetoeat.domain.preference.repository.MemberFoodPreferenceRepository;
import com.example.timetoeat.domain.terms.entity.TermsType;
import com.example.timetoeat.domain.terms.service.AgreementQueryService;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

import com.example.timetoeat.domain.preference.entity.MemberFoodPreference;

import java.util.*;

@Component
@RequiredArgsConstructor
public class RecentMenuService {
    private final ArticleMealQueryService articleMealQueryService;
    private final MemberFoodPreferenceRepository preferences;
    private final MemberCustomAllergyRepository customAllergies;
    private final AgreementQueryService agreements;
    private final MemberCustomFoodRepository customFoods;

    /**
     * 참여자별 최근 식사와 음식 취향. Socket 이 메뉴 제외 단계와 투표 후보에 쓴다.
     * 전에는 참여자마다 SQL 8~9개(N+1)였다. 이제 회원 id 목록으로 종류마다 한 번씩 읽는다(인원과 상관없이 6개).
     * 결과(순서·빈 항목·알레르기 동의 판정)는 회원마다 따로 읽던 것과 같다.
     */
    @Transactional(readOnly = true)
    public List<RecentMenuDto> getRecentMenus(Set<MemberId> memberIds) {
        List<Long> ids = memberIds.stream().map(MemberId::getId).toList();
        if (ids.isEmpty()) return List.of();
        Map<Long, RecentMealsResponse> meals = articleMealQueryService.getRecentMealsOf(ids);
        // 알레르기 동의가 없는 회원의 알레르기는 조율방(Socket)에 보내지 않는다(#326). 판정은 회원별 마지막 동의 줄 기준
        Set<Long> allergyOk = agreements.agreedMembers(ids, TermsType.ALLERGY);
        Map<Long, Map<PreferenceType, List<String>>> codes = new HashMap<>();
        for (MemberFoodPreference p : preferences.findByMember_IdInOrderByFoodCode_LabelAsc(ids)) {
            codes.computeIfAbsent(p.getMember().getId(), k -> new EnumMap<>(PreferenceType.class))
                    .computeIfAbsent(p.getType(), k -> new ArrayList<>()).add(p.getFoodCode().getCode());
        }
        Map<Long, Map<PreferenceType, List<String>>> customs = new HashMap<>();
        for (MemberCustomFood f : customFoods.findByMember_IdInOrderBySortOrderAscIdAsc(ids)) {
            customs.computeIfAbsent(f.getMember().getId(), k -> new EnumMap<>(PreferenceType.class))
                    .computeIfAbsent(f.getType(), k -> new ArrayList<>()).add(f.getLabel());
        }
        Map<Long, List<String>> customAllergyLabels = new HashMap<>();
        if (!allergyOk.isEmpty()) {
            for (MemberCustomAllergy a : customAllergies.findByMember_IdInOrderBySortOrderAscIdAsc(allergyOk)) {
                customAllergyLabels.computeIfAbsent(a.getMember().getId(), k -> new ArrayList<>()).add(a.getLabel());
            }
        }

        List<RecentMenuDto> out = new ArrayList<>(ids.size());
        for (Long id : ids) {
            // 직접 적은 메뉴(#454)는 투표 후보가 될 수 없어 빼도 뺄 게 없다. 메뉴 제외 단계에 보이지 않게 한다
            List<MenuItemDto> menuItems = meals.get(id).getItems().stream()
                    .filter(item -> !MenuName.isCustomCode(item.getCode()))
                    .map(item -> new MenuItemDto(item.getCode(), item.getLabel()))
                    .toList();
            Map<PreferenceType, List<String>> mine = codes.getOrDefault(id, Map.of());
            Map<PreferenceType, List<String>> myCustoms = customs.getOrDefault(id, Map.of());
            boolean ok = allergyOk.contains(id);
            out.add(new RecentMenuDto(
                    String.valueOf(id),
                    menuItems,
                    List.copyOf(mine.getOrDefault(PreferenceType.LIKE, List.of())),
                    List.copyOf(mine.getOrDefault(PreferenceType.DISLIKE, List.of())),
                    ok ? List.copyOf(mine.getOrDefault(PreferenceType.ALLERGY, List.of())) : List.of(),
                    ok ? List.copyOf(customAllergyLabels.getOrDefault(id, List.of())) : List.of(),
                    List.copyOf(myCustoms.getOrDefault(PreferenceType.LIKE, List.of())),
                    List.copyOf(myCustoms.getOrDefault(PreferenceType.DISLIKE, List.of()))
            ));
        }
        return out;
    }
}
