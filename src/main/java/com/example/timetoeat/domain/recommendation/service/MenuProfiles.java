package com.example.timetoeat.domain.recommendation.service;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.core.io.ClassPathResource;
import org.springframework.stereotype.Component;

import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.util.List;
import java.util.Map;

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

    private final Map<String, Profile> byCode;

    public MenuProfiles(ObjectMapper objectMapper) {
        this(load(objectMapper));
    }

    MenuProfiles(Map<String, Profile> byCode) {
        this.byCode = Map.copyOf(byCode);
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
