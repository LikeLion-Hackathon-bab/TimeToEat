package com.example.timetoeat.domain.recommendation.service;

import org.junit.jupiter.api.Test;
import org.springframework.core.io.ClassPathResource;
import tools.jackson.databind.ObjectMapper;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assertions.assertFalse;

/**
 * menu-profile.json 을 메뉴 이름(menus.tsv)으로 확인한다(#512).
 * 재료는 이름으로 짐작한 값이라 모든 메뉴를 볼 수는 없다. 이름만 봐도 분명한 것만 본다.
 */
class MenuProfilesTest {
    private static final String DAIRY = "90020002";
    private static final String JAPANESE = "90010003";
    private static final String WHEAT = "90020007";
    /** 밀가루 면·만두피·튀김옷이 드는 이름. 쌀국수는 쌀면이라 뺀다 */
    private static final Pattern WHEAT_NAME = Pattern.compile("면|국수|만두|우동|가스$|라면|스파게티|수제비|자장|짜장");
    private static final Set<String> NOT_WHEAT = Set.of("02011020");
    /** 빵가루·루·치즈·버터·크림이 드는 이름 */
    private static final Pattern DAIRY_NAME = Pattern.compile("크림|치즈|카레|하이라이스|돈가스|가스$|오므라이스|햄버거스테이크");
    private static final Pattern JAPANESE_NAME = Pattern.compile("초밥|롤$|우동");
    /** 우동이지만 한식 분식(김치우동)·중식(삼선우동)으로 파는 메뉴 */
    private static final Set<String> NOT_JAPANESE = Set.of("02011005", "02011016");

    private final MenuProfiles profiles = new MenuProfiles(new ObjectMapper());

    @Test
    void isMealUsesProfileThenNewMealTable() {
        assertTrue(profiles.isMeal("02011027"));   // 자장면 m 1
        assertTrue(profiles.isMeal("10012008"));   // 탕수육 m 1
        assertFalse(profiles.isMeal("11011002"));  // 단무지무침 m 0
        assertFalse(profiles.isMeal("12011008"));  // 배추김치 m 0
        assertTrue(profiles.isMeal("91010005"));   // 토스트: extra-meals.tsv 의 새 식사 메뉴
        assertFalse(profiles.isMeal("U1a2b3c4d")); // 직접 적은 메뉴
        assertFalse(profiles.isMeal("99999999"));
        assertFalse(profiles.isMeal(null));
    }

    @Test
    void sameDishGroupsFromTableAndSameName() {
        assertEquals(List.of("04012004", "04013003", "04013024"), profiles.sameDish("04013003"), "뼈다귀해장국·감자탕·뼈해장국");
        assertEquals(List.of("01015017", "04011009"), profiles.sameDish("04011009"), "이름이 같은 소머리국밥 두 코드");
        assertEquals(List.of("02011012", "96010013"), profiles.sameDish("96010013"), "메밀국수·냉모밀");
        assertEquals(List.of("06012005"), List.of(profiles.dishOf("06012008")), "불고기·소불고기는 같은 값");
        assertEquals(List.of("02011029"), profiles.sameDish("02011029"), "묶음이 없으면 자기 하나");
        assertEquals(Set.of("05012003", "94010009", "02011029"), profiles.withSameDish(List.of("94010009", "02011029")));
    }

    /** 아침에 뒤로 보내는 표의 코드는 모두 식사 메뉴이고, 둘째 칸 이름이 menus.tsv 와 같다(오타 막기) */
    @Test
    void breakfastHeavyCodesAreKnownMealsWithSameName() throws IOException {
        Map<String, String> names = names();
        try (var r = new BufferedReader(new InputStreamReader(
                new ClassPathResource("menu/breakfast-heavy.tsv").getInputStream(), StandardCharsets.UTF_8))) {
            String line;
            int rows = 0;
            while ((line = r.readLine()) != null) {
                if (line.isBlank() || line.startsWith("#")) continue;
                rows++;
                String[] f = line.split("\t");
                assertTrue(profiles.isMeal(f[0]), "식사 메뉴가 아닌 코드: " + line);
                assertEquals(names.get(f[0]), f[1], "이름이 menus.tsv 와 달라요: " + line);
                assertTrue(profiles.heavyForBreakfast(f[0]));
            }
            assertTrue(rows >= 30);
        }
        // 같은 음식 묶음도 같이 본다: 보쌈(94010009)이 무거우면 수육도
        assertTrue(profiles.heavyForBreakfast("05012003"));
        // 아침에도 흔한 메뉴는 넣지 않는다
        for (String light : List.of("01015018", "01016020", "03011008", "04017001", "91010005", "91010023", "04012004"))
            assertFalse(profiles.heavyForBreakfast(light), light);
    }

    /** 묶음의 코드는 모두 식사 메뉴이고 menus.tsv 에 있다(오타 막기) */
    @Test
    void sameDishCodesAreKnownMeals() throws IOException {
        Map<String, String> names = names();
        try (var r = new BufferedReader(new InputStreamReader(
                new ClassPathResource("menu/same-dish.tsv").getInputStream(), StandardCharsets.UTF_8))) {
            String line;
            int groups = 0;
            while ((line = r.readLine()) != null) {
                if (line.isBlank() || line.startsWith("#")) continue;
                groups++;
                for (String code : line.split("\t")[0].split(",")) {
                    assertTrue(names.containsKey(code.trim()), "menus.tsv 에 없는 코드: " + code);
                    assertTrue(profiles.isMeal(code.trim()), "식사 메뉴가 아닌 코드: " + code);
                }
            }
            assertTrue(groups >= 5);
        }
    }

    @Test
    void mealMenusWithDairyInTheNameHaveDairy() throws IOException {
        List<String> missing = new ArrayList<>();
        int checked = 0;
        for (var e : names().entrySet()) {
            MenuProfiles.Profile p = profiles.get(e.getKey());
            if (p == null || !p.meal() || !DAIRY_NAME.matcher(e.getValue()).find()) continue;
            checked++;
            if (!p.a().contains(DAIRY)) missing.add(e.getKey() + " " + e.getValue());
        }
        assertTrue(checked >= 10, "확인한 메뉴가 너무 적어요: " + checked);
        assertEquals(List.of(), missing, "유제품 재료가 빠진 식사 메뉴");
    }

    /** 새 식사 메뉴(extra-meals.tsv)도 같은 이름 규칙을 지킨다. 카츠·가츠는 돈가스와 같은 튀김옷이다 */
    private static final Pattern EXTRA_DAIRY_NAME = Pattern.compile("크림|치즈|카레|커리|카츠|가츠|그라탕|리조또|라자냐|까르보나라|피자");

    @Test
    void newMealMenusWithDairyInTheNameHaveDairy() {
        List<String> missing = new ArrayList<>();
        int checked = 0;
        for (MenuProfiles.Extra e : profiles.extras()) {
            if (!EXTRA_DAIRY_NAME.matcher(e.label()).find()) continue;
            checked++;
            if (!e.profile().a().contains(DAIRY)) missing.add(e.code() + " " + e.label());
        }
        assertTrue(checked >= 10, "확인한 메뉴가 너무 적어요: " + checked);
        assertEquals(List.of(), missing, "유제품 재료가 빠진 새 식사 메뉴");
    }

    /** 이름만 다른 같은 음식은 알레르기 재료(계란~밀가루)가 같아야 한다. 한쪽만 걸러지면 다른 쪽이 그대로 추천된다 */
    @Test
    void sameDishUnderTwoNamesHasSameAllergens() {
        Map<String, MenuProfiles.Profile> extra = new LinkedHashMap<>();
        for (MenuProfiles.Extra e : profiles.extras()) extra.put(e.code(), e.profile());
        // 메밀국수(소바)·냉모밀. 냉모밀 줄은 두 사람이 따로 적어 합친 값이다(extra-meals.tsv 머리말)
        List<List<String>> pairs = List.of(List.of("02011012", "96010013"));
        for (List<String> pair : pairs) {
            List<Set<String>> sets = new ArrayList<>();
            for (String code : pair) {
                MenuProfiles.Profile p = profiles.get(code) != null ? profiles.get(code) : extra.get(code);
                sets.add(p.a().stream().filter(a -> a.compareTo("90020007") <= 0).collect(java.util.stream.Collectors.toSet()));
            }
            assertEquals(sets.get(0), sets.get(1), "알레르기 재료가 다른 같은 음식: " + pair);
        }
    }

    @Test
    void mealMenusWithWheatInTheNameHaveWheat() throws IOException {
        List<String> missing = new ArrayList<>();
        int checked = 0;
        for (var e : names().entrySet()) {
            MenuProfiles.Profile p = profiles.get(e.getKey());
            if (p == null || !p.meal() || NOT_WHEAT.contains(e.getKey())) continue;
            if (!WHEAT_NAME.matcher(e.getValue()).find()) continue;
            checked++;
            if (!p.a().contains(WHEAT)) missing.add(e.getKey() + " " + e.getValue());
        }
        assertTrue(checked >= 20, "확인한 메뉴가 너무 적어요: " + checked);
        assertEquals(List.of(), missing, "밀 재료가 빠진 식사 메뉴");
    }

    @Test
    void sushiRollAndUdonAreJapaneseFirst() throws IOException {
        List<String> wrong = new ArrayList<>();
        int checked = 0;
        for (var e : names().entrySet()) {
            MenuProfiles.Profile p = profiles.get(e.getKey());
            if (p == null || !p.meal() || NOT_JAPANESE.contains(e.getKey())) continue;
            if (!JAPANESE_NAME.matcher(e.getValue()).find()) continue;
            checked++;
            if (p.c().isEmpty() || !JAPANESE.equals(p.c().get(0))) wrong.add(e.getKey() + " " + e.getValue() + " " + p.c());
        }
        assertTrue(checked >= 10, "확인한 메뉴가 너무 적어요: " + checked);
        assertEquals(List.of(), wrong, "대표 종류가 일식이 아닌 초밥·롤·우동");
        assertEquals(JAPANESE, profiles.kindOf("01016011"), "연어초밥");
    }

    /** menus.tsv 의 코드 → 이름. 이름이 코드와 같은 줄(이름 없는 코드)은 뺀다. */
    private static Map<String, String> names() throws IOException {
        Map<String, String> out = new LinkedHashMap<>();
        try (var r = new BufferedReader(new InputStreamReader(
                new ClassPathResource("menu/menus.tsv").getInputStream(), StandardCharsets.UTF_8))) {
            String line;
            while ((line = r.readLine()) != null) {
                if (line.isBlank() || line.startsWith("#")) continue;
                String[] f = line.split("\t", -1);
                if (f.length < 2 || f[0].equals(f[1].trim())) continue;
                out.put(f[0], f[1].trim());
            }
        }
        return out;
    }
}
