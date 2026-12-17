package com.example.timetoeat.domain.recommendation.service;

import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.ObjectMapper;
import org.springframework.core.io.ClassPathResource;
import org.springframework.stereotype.Component;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/**
 * 메뉴 코드별 프로필(resources/menu/menu-profile.json). 추천 AI 메뉴 405개 기준.
 * 이 JSON 이 원본이다. Socket src/domain/menu/data/menu-profile.ts 는 Socket 저장소의 scripts/menu-profile.mjs 가
 * 이 JSON 으로 만든다(`npm run menu:sync -- <TimeToEat 경로>`). 여기를 고치면 Socket 에서 다시 만들고, Socket PR CI 가 두 표를 비교한다.
 * 새 메뉴 표(extra-meals.tsv)도 같다: Socket scripts/sync-extra-meals.mjs 가 extra-menu-profile.ts 를 만든다.
 * - m: 1 이면 한 끼 식사 메뉴, 0 이면 반찬·김치·떡·국 같은 곁들이
 * - c: 음식 종류 코드(온보딩 취향 90010001 한식 … 90010009 카페/디저트)
 * - a: 들어 있을 수 있는 재료 묶음 코드(온보딩 알레르기 90020001 계란 … 90020012 특이 식감)
 */
@Component
public class MenuProfiles {

    public record Profile(int m, List<String> c, List<String> a) {
        public boolean meal() {
            return m == 1;
        }
    }

    /**
     * 추천 AI 가 모르는 새 메뉴(menus.tsv 의 9로 시작하는 코드, #454·#482) 중 한 끼 식사로 추천할 것(resources/menu/extra-meals.tsv).
     * profile 의 a 에는 싫어할 수 있는 재료(내장·향신료·비린 해산물·특수부위)와, 다섯째 칸이 있으면 알레르기 재료(계란~밀가루)가 들어 있다.
     * allergyKnown 은 다섯째 칸(알레르기 재료)이 있는 줄이다. 없는 줄은 알레르기를 등록한 회원에게 올리지 않는다.
     */
    public record Extra(String code, String label, Profile profile, boolean allergyKnown) {
    }

    private final Map<String, Profile> byCode;
    private final List<Extra> extras;
    private final Map<String, Profile> extraByCode;
    /** 프로필이 있는 식사 메뉴 중 이름(menus.tsv)을 아는 것. 추천 서버가 실패했을 때 후보로 쓴다(#516). */
    private final List<Meal> localMeals;
    /** 같은 음식 묶음: 코드 → 묶음의 코드들(자기 포함). 묶음이 없는 코드는 없다(same-dish.tsv + 이름이 같은 코드). */
    private final Map<String, List<String>> sameDish;
    /** 아침(한국 시각 5~10시 전)에 뒤로 보내는 무거운 메뉴(breakfast-heavy.tsv + 같은 음식 묶음). */
    private final java.util.Set<String> breakfastHeavy;

    /** 추천 서버 없이 쓸 수 있는 식사 메뉴. */
    public record Meal(String code, String label) {
    }

    // 생성자는 하나만 둔다. 둘이면 Spring 이 기본 생성자를 찾다가 빈을 만들지 못한다
    public MenuProfiles(ObjectMapper objectMapper) {
        this.byCode = Map.copyOf(load(objectMapper));
        this.extras = List.copyOf(loadExtras());
        Map<String, Profile> byExtra = new java.util.HashMap<>();
        for (Extra e : extras) byExtra.put(e.code(), e.profile());
        this.extraByCode = Map.copyOf(byExtra);
        Map<String, String> names = loadNames();
        List<Meal> meals = new ArrayList<>();
        for (var e : new java.util.TreeMap<>(byCode).entrySet()) {
            String label = names.get(e.getKey());
            if (e.getValue().meal() && label != null) meals.add(new Meal(e.getKey(), label));
        }
        this.localMeals = List.copyOf(meals);
        this.sameDish = Map.copyOf(loadSameDish(names));
        this.breakfastHeavy = java.util.Set.copyOf(withSameDish(loadCodeList("menu/breakfast-heavy.tsv")));
    }

    /** 첫 칸이 메뉴 코드인 표(코드\t이름). # 줄과 빈 줄은 건너뛴다. */
    private static List<String> loadCodeList(String path) {
        List<String> out = new ArrayList<>();
        try (BufferedReader r = new BufferedReader(new InputStreamReader(
                new ClassPathResource(path).getInputStream(), StandardCharsets.UTF_8))) {
            String line;
            while ((line = r.readLine()) != null) {
                if (line.isBlank() || line.startsWith("#")) continue;
                out.add(line.split("\t", -1)[0].trim());
            }
        } catch (IOException e) {
            throw new UncheckedIOException(path + " 를 읽지 못했어요", e);
        }
        return out;
    }

    /** 아침에 먹기엔 무거운 메뉴인가(치킨·피자·족발·고기구이·찜·회 등). 같은 음식 묶음도 같다. */
    public boolean heavyForBreakfast(String code) {
        return code != null && breakfastHeavy.contains(code);
    }

    /**
     * same-dish.tsv 의 묶음과, menus.tsv 에서 이름이 똑같은 코드 묶음. 둘이 겹치면 합친다.
     */
    private static Map<String, List<String>> loadSameDish(Map<String, String> names) {
        List<List<String>> groups = new ArrayList<>();
        Map<String, List<String>> byLabel = new java.util.TreeMap<>();
        for (var e : new java.util.TreeMap<>(names).entrySet()) {
            byLabel.computeIfAbsent(e.getValue(), k -> new ArrayList<>()).add(e.getKey());
        }
        for (List<String> codes : byLabel.values()) if (codes.size() > 1) groups.add(codes);
        try (BufferedReader r = new BufferedReader(new InputStreamReader(
                new ClassPathResource("menu/same-dish.tsv").getInputStream(), StandardCharsets.UTF_8))) {
            String line;
            while ((line = r.readLine()) != null) {
                if (line.isBlank() || line.startsWith("#")) continue;
                List<String> codes = codes(line.split("\t", -1)[0]);
                if (codes.size() < 2) throw new IllegalStateException("same-dish.tsv 묶음은 코드가 둘 이상이어야 해요: " + line);
                groups.add(codes);
            }
        } catch (IOException e) {
            throw new UncheckedIOException("same-dish.tsv 를 읽지 못했어요", e);
        }
        Map<String, java.util.Set<String>> merged = new java.util.HashMap<>();
        for (List<String> g : groups) {
            java.util.Set<String> all = new java.util.TreeSet<>(g);
            for (String c : g) if (merged.containsKey(c)) all.addAll(merged.get(c));
            for (String c : all) merged.put(c, all);
        }
        Map<String, List<String>> out = new java.util.HashMap<>();
        merged.forEach((c, all) -> out.put(c, List.copyOf(all)));
        return out;
    }

    /** 같은 음식 묶음의 코드들(자기 포함). 묶음이 없으면 자기 하나. */
    public List<String> sameDish(String code) {
        if (code == null) return List.of();
        return sameDish.getOrDefault(code, List.of(code));
    }

    /** 같은 음식이면 같은 값(묶음의 가장 작은 코드). 묶음이 없으면 코드 그대로. */
    public String dishOf(String code) {
        return sameDish(code).isEmpty() ? code : sameDish(code).get(0);
    }

    /** codes 와 그 같은 음식 묶음 코드를 모두 담은 집합. */
    public java.util.Set<String> withSameDish(java.util.Collection<String> codes) {
        java.util.Set<String> out = new java.util.LinkedHashSet<>();
        if (codes != null) for (String c : codes) if (c != null) out.addAll(sameDish(c));
        return out;
    }

    /** menus.tsv 의 코드 → 이름. 이름이 코드와 같은 줄(이름을 모르는 코드)은 뺀다. */
    private static Map<String, String> loadNames() {
        Map<String, String> out = new java.util.HashMap<>();
        try (BufferedReader r = new BufferedReader(new InputStreamReader(
                new ClassPathResource("menu/menus.tsv").getInputStream(), StandardCharsets.UTF_8))) {
            String line;
            while ((line = r.readLine()) != null) {
                if (line.isBlank() || line.startsWith("#")) continue;
                String[] f = line.split("\t", -1);
                if (f.length < 2) continue;
                String code = f[0].trim();
                String label = f[1].trim();
                if (label.isEmpty() || label.equals(code)) continue;
                out.put(code, label);
            }
        } catch (IOException e) {
            throw new UncheckedIOException("menus.tsv 를 읽지 못했어요", e);
        }
        return out;
    }

    private static Map<String, Profile> load(ObjectMapper objectMapper) {
        try (InputStream in = new ClassPathResource("menu/menu-profile.json").getInputStream()) {
            return objectMapper.readValue(in, new TypeReference<Map<String, Profile>>() {
            });
        } catch (IOException e) {
            throw new UncheckedIOException("menu-profile.json 을 읽지 못했어요", e);
        }
    }

    private static final java.util.regex.Pattern ALLERGY_CODE = java.util.regex.Pattern.compile("900200(0[1-7])");

    private static List<Extra> loadExtras() {
        List<Extra> out = new ArrayList<>();
        try (BufferedReader r = new BufferedReader(new InputStreamReader(
                new ClassPathResource("menu/extra-meals.tsv").getInputStream(), StandardCharsets.UTF_8))) {
            String line;
            while ((line = r.readLine()) != null) {
                if (line.isBlank() || line.startsWith("#")) continue;
                String[] f = line.split("\t", -1);
                if (f.length < 4) throw new IllegalStateException("extra-meals.tsv 칸이 모자라요: " + line);
                // 다섯째 칸이 비면 재료를 모르는 메뉴. 재료가 정말 없으면 '-' 로 적는다.
                boolean known = f.length >= 5 && !f[4].isBlank();
                List<String> a = new ArrayList<>(codes(f[2]));
                if (known && !f[4].trim().equals("-")) for (String c : codes(f[4])) {
                    if (!ALLERGY_CODE.matcher(c).matches())
                        throw new IllegalStateException("extra-meals.tsv 재료 코드가 이상해요: " + c + " / " + line);
                    if (!a.contains(c)) a.add(c);
                }
                out.add(new Extra(f[0], f[3].trim(), new Profile(1, codes(f[1]), List.copyOf(a)), known));
            }
        } catch (IOException e) {
            throw new UncheckedIOException("extra-meals.tsv 를 읽지 못했어요", e);
        }
        return out;
    }

    private static List<String> codes(String cell) {
        return cell.isBlank() ? List.of() : List.of(cell.trim().split("\\s*,\\s*"));
    }

    /** 추천 AI 후보에 더할 새 식사 메뉴. */
    public List<Extra> extras() {
        return extras;
    }

    /** 추천 서버가 실패했을 때 후보로 쓸 식사 메뉴(코드 순). 섞는 것은 부르는 쪽이 한다. */
    public List<Meal> localMeals() {
        return localMeals;
    }

    /** 대표 음식 종류(첫 종류). 원래 메뉴·새 메뉴 모두. 모르면 null. */
    public String kindOf(String code) {
        Profile p = get(code);
        if (p == null) p = extraByCode.get(code);
        return p == null || p.c().isEmpty() ? null : p.c().get(0);
    }

    /**
     * 한 끼 식사 메뉴인가. menu-profile 의 m 이 1 이거나 새 식사 메뉴 표(extra-meals.tsv)에 있으면 true.
     * 반찬·김치·국(m 0), 프로필이 없는 코드, 직접 적은 메뉴(U…)는 false.
     */
    public boolean isMeal(String code) {
        if (code == null) return false;
        Profile p = byCode.get(code);
        if (p != null) return p.meal();
        return extraByCode.containsKey(code);
    }

    /** 프로필이 없으면 null. 새로 생긴 메뉴일 수 있다. */
    public Profile get(String code) {
        return code == null ? null : byCode.get(code);
    }

    public int size() {
        return byCode.size();
    }
}
