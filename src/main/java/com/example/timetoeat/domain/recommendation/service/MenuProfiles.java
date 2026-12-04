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
import java.util.Set;

/**
 * 메뉴 코드별 프로필(resources/menu/menu-profile.json). 추천 AI 메뉴 405개 기준.
 * Socket src/domain/menu/data/menu-profile.ts 와 같은 값이다. 한쪽을 고치면 다른 쪽도 고친다.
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
     * 추천 AI 가 모르는 새 메뉴(menus.tsv 의 9로 시작하는 코드, #454·#482) 중 한 끼 식사인 것.
     * 재료 정보가 없어서 알레르기를 등록한 회원에게는 올리지 않는다.
     */
    public record Extra(String code, String label, String kind) {
    }

    /** 새 메뉴 코드 앞 네 자리 → 음식 종류. 빵(9101)·디저트·카페(9201)는 한 끼가 아니라 뺀다. */
    static final Map<String, String> EXTRA_KIND = Map.of(
            "9301", "90010004", // 양식
            "9401", "90010001", // 고기구이(한식)
            "9501", "90010006", // 분식
            "9601", "90010003", // 일식
            "9801", "90010004"  // 샐러드(양식)
    );
    /** 9701 은 중식과 아시안이 섞여 있다. 중식인 코드만 따로 적고 나머지는 아시안. */
    static final Set<String> EXTRA_CHINESE = Set.of("97010001", "97010002", "97010003", "97010004", "97010005", "97010013");

    private final Map<String, Profile> byCode;
    private final List<Extra> extras;

    // 생성자는 하나만 둔다. 둘이면 Spring 이 기본 생성자를 찾다가 빈을 만들지 못한다
    public MenuProfiles(ObjectMapper objectMapper) {
        this.byCode = Map.copyOf(load(objectMapper));
        this.extras = List.copyOf(loadExtras());
    }

    private static List<Extra> loadExtras() {
        List<Extra> out = new ArrayList<>();
        try (BufferedReader r = new BufferedReader(new InputStreamReader(
                new ClassPathResource("menu/menus.tsv").getInputStream(), StandardCharsets.UTF_8))) {
            String line;
            while ((line = r.readLine()) != null) {
                if (line.isBlank() || line.startsWith("#")) continue;
                String[] f = line.split("\t");
                if (f.length < 2 || !f[0].startsWith("9")) continue;
                String kind = kindOfExtra(f[0]);
                if (kind != null) out.add(new Extra(f[0], f[1].trim(), kind));
            }
        } catch (IOException e) {
            throw new UncheckedIOException("menus.tsv 를 읽지 못했어요", e);
        }
        return out;
    }

    static String kindOfExtra(String code) {
        if (code.startsWith("9701")) return EXTRA_CHINESE.contains(code) ? "90010002" : "90010005";
        return code.length() < 4 ? null : EXTRA_KIND.get(code.substring(0, 4));
    }

    /** 추천 AI 후보에 더할 새 식사 메뉴. */
    public List<Extra> extras() {
        return extras;
    }

    private static Map<String, Profile> load(ObjectMapper objectMapper) {
        try (InputStream in = new ClassPathResource("menu/menu-profile.json").getInputStream()) {
            return objectMapper.readValue(in, new TypeReference<Map<String, Profile>>() {
            });
        } catch (IOException e) {
            throw new UncheckedIOException("menu-profile.json 을 읽지 못했어요", e);
        }
    }

    /** 프로필이 없으면 null. 새로 생긴 메뉴일 수 있다. */
    public Profile get(String code) {
        return code == null ? null : byCode.get(code);
    }

    public int size() {
        return byCode.size();
    }
}
