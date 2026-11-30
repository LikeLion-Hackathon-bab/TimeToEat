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

import java.util.List;
import java.util.Set;

@Component
@RequiredArgsConstructor
public class RecentMenuService {
    private final ArticleMealQueryService articleMealQueryService;
    private final MemberFoodPreferenceRepository preferences;
    private final MemberCustomAllergyRepository customAllergies;
    private final AgreementQueryService agreements;
    private final MemberCustomFoodRepository customFoods;

    /** 참여자별 최근 식사와 음식 취향. Socket 이 메뉴 제외 단계와 투표 후보에 쓴다. */
    @Transactional(readOnly = true)
    public List<RecentMenuDto> getRecentMenus(Set<MemberId> memberIds) {
        return memberIds.stream()
                .map(memberId -> {
                    Long id = memberId.getId();
                    RecentMealsResponse mealsResponse = articleMealQueryService.getMyRecentMeals(id);

                    // 직접 적은 메뉴(#454)는 투표 후보가 될 수 없어 빼도 뺄 게 없다. 메뉴 제외 단계에 보이지 않게 한다
                    List<MenuItemDto> menuItems = mealsResponse.getItems().stream()
                            .filter(item -> !MenuName.isCustomCode(item.getCode()))
                            .map(item -> new MenuItemDto(
                                    item.getCode(),
                                    item.getLabel()
                            ))
                            .toList();

                    // 알레르기 동의가 없는 회원의 알레르기는 조율방(Socket)에 보내지 않는다(#326).
                    boolean allergyOk = agreements.isAgreed(id, TermsType.ALLERGY);
                    return new RecentMenuDto(
                            String.valueOf(id),
                            menuItems,
                            codes(id, PreferenceType.LIKE),
                            codes(id, PreferenceType.DISLIKE),
                            allergyOk ? codes(id, PreferenceType.ALLERGY) : List.of(),
                            allergyOk
                                    ? customAllergies.findByMember_IdOrderBySortOrderAscIdAsc(id).stream()
                                            .map(MemberCustomAllergy::getLabel)
                                            .toList()
                                    : List.of(),
                            customLabels(id, PreferenceType.LIKE),
                            customLabels(id, PreferenceType.DISLIKE)
                    );
                })
                .toList();
    }

    private List<String> customLabels(Long memberId, PreferenceType type) {
        return customFoods.findByMember_IdAndTypeOrderBySortOrderAscIdAsc(memberId, type).stream()
                .map(MemberCustomFood::getLabel)
                .toList();
    }

    private List<String> codes(Long memberId, PreferenceType type) {
        return preferences.findByMember_IdAndTypeOrderByFoodCode_LabelAsc(memberId, type).stream()
                .map(p -> p.getFoodCode().getCode())
                .toList();
    }
}
