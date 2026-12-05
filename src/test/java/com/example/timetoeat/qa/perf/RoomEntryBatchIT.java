package com.example.timetoeat.qa.perf;

import com.example.timetoeat.domain.article.service.ArticleMealQueryService;
import com.example.timetoeat.domain.article.service.MenuName;
import com.example.timetoeat.domain.member.entity.MemberEntity;
import com.example.timetoeat.domain.participation.application.service.ParticipationInfoService;
import com.example.timetoeat.domain.post.adap.in.dto.MenuItemDto;
import com.example.timetoeat.domain.post.adap.in.dto.RecentMenuDto;
import com.example.timetoeat.domain.post.application.service.RecentMenuService;
import com.example.timetoeat.domain.post.domain.vo.member.MemberId;
import com.example.timetoeat.domain.preference.dto.request.OnboardingPreferenceRequest;
import com.example.timetoeat.domain.preference.entity.MemberCustomAllergy;
import com.example.timetoeat.domain.preference.entity.MemberCustomFood;
import com.example.timetoeat.domain.preference.entity.PreferenceType;
import com.example.timetoeat.domain.preference.repository.MemberCustomAllergyRepository;
import com.example.timetoeat.domain.preference.repository.MemberCustomFoodRepository;
import com.example.timetoeat.domain.preference.repository.MemberFoodPreferenceRepository;
import com.example.timetoeat.domain.preference.service.PreferenceCommandService;
import com.example.timetoeat.domain.terms.entity.TermsType;
import com.example.timetoeat.domain.terms.service.AgreementQueryService;
import com.example.timetoeat.qa.QaIntegrationSupport;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.annotation.Import;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.ObjectMapper;

import java.sql.Timestamp;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.*;

import static org.junit.jupiter.api.Assertions.*;

/**
 * 대기실 입장·시드 때 Socket 에 보내는 참여자 정보(이름·사진, 최근 식사·취향)를 묶음 조회로 만든다.
 * 1) 회원마다 따로 읽던 방식과 결과(JSON)가 같다: 순서, 기록 없는 회원, 알레르기 동의 판정(마지막 줄·지금 버전).
 * 2) SQL 수가 인원과 상관없다(2명 = 6명).
 */
@Import(StatementCounter.Config.class)
class RoomEntryBatchIT extends QaIntegrationSupport {
    @Autowired RecentMenuService recentMenus;
    @Autowired ParticipationInfoService participations;
    @Autowired PreferenceCommandService prefCommands;
    @Autowired ArticleMealQueryService meals;
    @Autowired AgreementQueryService agreements;
    @Autowired MemberFoodPreferenceRepository prefs;
    @Autowired MemberCustomAllergyRepository customAllergies;
    @Autowired MemberCustomFoodRepository customFoods;
    @Autowired TransactionTemplate tx;
    @Autowired ObjectMapper json;

    private MemberEntity withTaste(String name) {
        MemberEntity m = member(name);
        prefCommands.saveOnboarding(m.getId(), OnboardingPreferenceRequest.builder()
                .likedCodes(List.of("90010002"))
                .dislikedCodes(List.of("90010003"))
                .allergyCodes(List.of("90020005"))
                .customAllergyLabels(List.of("새우", "땅콩"))
                .customLikedFoods(List.of("마라탕", "떡볶이"))
                .customDislikedFoods(List.of("고수"))
                .build());
        return m;
    }

    private void ate(MemberEntity m, String code, String label, int hoursAgo) {
        Timestamp at = Timestamp.valueOf(LocalDateTime.now().minusHours(hoursAgo));
        jdbc.update("insert into article(author_id,image_url,meal_date,meal_time,like_count,comment_count,created_at,updated_at,version) values (?,?,?,?,0,0,?,?,0)",
                m.getId(), "https://cdn.example.invalid/" + UUID.randomUUID() + ".png", LocalDate.now(), "12:00:00", at, at);
        long art = jdbc.queryForObject("select last_insert_id()", Long.class);
        jdbc.update("insert into meal_log(article_id,member_id,code,label,confidence,ts_utc,created_at,updated_at) values (?,?,?,?,?,?,?,?)",
                art, m.getId(), code, label, 0.9, at, at, at);
    }

    private void allergyRow(MemberEntity m, boolean agreed, String version) {
        jdbc.update("insert into member_agreement (member_id, terms_type, terms_version, agreed, created_at) values (?, 'ALLERGY', ?, ?, now())",
                m.getId(), version, agreed);
    }

    /** 고치기 전 코드와 같은 방식으로 회원마다 따로 만든 기대값. */
    private RecentMenuDto oneByOne(Long id) {
        return tx.execute(st -> {
            var items = meals.getMyRecentMeals(id).getItems().stream()
                    .filter(i -> !MenuName.isCustomCode(i.getCode()))
                    .map(i -> new MenuItemDto(i.getCode(), i.getLabel())).toList();
            boolean ok = agreements.isAgreed(id, TermsType.ALLERGY);
            java.util.function.Function<PreferenceType, List<String>> codes = t ->
                    prefs.findByMember_IdAndTypeOrderByFoodCode_LabelAsc(id, t).stream().map(p -> p.getFoodCode().getCode()).toList();
            java.util.function.Function<PreferenceType, List<String>> custom = t ->
                    customFoods.findByMember_IdAndTypeOrderBySortOrderAscIdAsc(id, t).stream().map(MemberCustomFood::getLabel).toList();
            return new RecentMenuDto(String.valueOf(id), items, codes.apply(PreferenceType.LIKE), codes.apply(PreferenceType.DISLIKE),
                    ok ? codes.apply(PreferenceType.ALLERGY) : List.of(),
                    ok ? customAllergies.findByMember_IdOrderBySortOrderAscIdAsc(id).stream().map(MemberCustomAllergy::getLabel).toList() : List.of(),
                    custom.apply(PreferenceType.LIKE), custom.apply(PreferenceType.DISLIKE));
        });
    }

    @Test
    void sameResultAsOneByOneAndConstantSql() throws Exception {
        MemberEntity agreed = withTaste("묶음동의");
        ate(agreed, "01010101", "비빔밥", 2);
        ate(agreed, "01010101", "비빔밥", 30);
        ate(agreed, "01010102", "김밥", 5);
        ate(agreed, MenuName.CUSTOM_PREFIX + "000001", "직접 적은 메뉴", 3);
        ate(agreed, "01010103", "라면", 100); // 72시간 밖
        MemberEntity withdrawn = withTaste("묶음철회");
        allergyRow(withdrawn, false, TermsType.ALLERGY.getVersion()); // 나중 줄에서 철회
        ate(withdrawn, "01010102", "김밥", 1);
        MemberEntity oldVersion = withTaste("묶음옛버전");
        allergyRow(oldVersion, true, "0"); // 나중 줄이 옛 버전
        MemberEntity nothing = memberWithoutAgreements("묶음기록없음");
        MemberEntity plain = member("묶음취향없음");
        MemberEntity agreed2 = withTaste("묶음동의2");
        allergyRow(agreed2, false, TermsType.ALLERGY.getVersion()); // 철회했다가
        allergyRow(agreed2, true, TermsType.ALLERGY.getVersion());  // 다시 동의(마지막 줄이 동의)

        List<MemberEntity> six = List.of(nothing, agreed, withdrawn, plain, oldVersion, agreed2);
        Set<MemberId> ids = new LinkedHashSet<>();
        six.forEach(m -> ids.add(new MemberId(m.getId())));

        List<RecentMenuDto> batch = recentMenus.getRecentMenus(ids);
        List<RecentMenuDto> expected = six.stream().map(m -> oneByOne(m.getId())).toList();
        assertEquals(json.writeValueAsString(expected), json.writeValueAsString(batch));
        // 철회·옛 버전 회원의 알레르기는 나가지 않는다(#326)
        assertTrue(batch.get(2).allergies().isEmpty() && batch.get(2).customAllergies().isEmpty());
        assertTrue(batch.get(4).allergies().isEmpty() && batch.get(4).customAllergies().isEmpty());
        assertEquals(List.of("새우", "땅콩"), batch.get(1).customAllergies());
        assertEquals(List.of("새우", "땅콩"), batch.get(5).customAllergies()); // 다시 동의한 회원
        var codes = batch.get(1).menu().stream().map(MenuItemDto::code).toList();
        assertTrue(codes.contains("01010101") && codes.stream().noneMatch(MenuName::isCustomCode) && !codes.contains("01010103"), codes.toString());

        var people = participations.getParticipations(ids);
        assertEquals(six.stream().map(m -> String.valueOf(m.getId())).toList(), people.stream().map(p -> p.userId()).toList());

        // SQL 수: 2명과 6명이 같다
        Set<MemberId> two = new LinkedHashSet<>(List.of(new MemberId(agreed.getId()), new MemberId(withdrawn.getId())));
        StatementCounter.reset();
        recentMenus.getRecentMenus(two);
        participations.getParticipations(two);
        int small = StatementCounter.count();
        StatementCounter.reset();
        recentMenus.getRecentMenus(ids);
        participations.getParticipations(ids);
        int big = StatementCounter.count();
        System.out.println("ROOM-ENTRY-SQL 2명=" + small + " 6명=" + big);
        assertEquals(small, big, "인원이 늘면 SQL 도 늘어남(N+1)");

        // 없는 회원이 섞이면 전처럼 예외
        Set<MemberId> missing = new LinkedHashSet<>(List.of(new MemberId(agreed.getId()), new MemberId(987654321L)));
        assertThrows(IllegalStateException.class, () -> participations.getParticipations(missing));
    }
}
