package com.example.timetoeat.qa;

import com.example.timetoeat.domain.post.application.service.RecentMenuService;
import com.example.timetoeat.domain.post.domain.vo.member.MemberId;
import com.example.timetoeat.domain.preference.dto.request.OnboardingPreferenceRequest;
import com.example.timetoeat.domain.preference.service.PreferenceCommandService;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

import java.util.List;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.*;

/** 방을 만들 때 Socket 에 보내는 recentMenu 항목에 참여자 음식 취향이 같이 간다(메뉴 투표 후보에 쓴다). */
class RecentMenuTasteIT extends QaIntegrationSupport {
    @Autowired RecentMenuService recentMenus;
    @Autowired PreferenceCommandService preferences;
    @Autowired ObjectMapper json;

    @Test
    void recentMenuCarriesTasteForSocket() throws Exception {
        var me = member("취향");
        var plain = member("취향없음");
        var req = OnboardingPreferenceRequest.builder()
                .likedCodes(List.of("90010002"))
                .dislikedCodes(List.of("90010003"))
                .allergyCodes(List.of("90020005"))
                .customAllergyLabels(List.of("새우"))
                .customLikedLabels(List.of("마라탕", "떡볶이"))
                .customDislikedLabels(List.of("고수"))
                .build();
        preferences.saveOnboarding(me.getId(), req);

        var out = recentMenus.getRecentMenus(Set.of(new MemberId(me.getId()), new MemberId(plain.getId())));
        var mine = out.stream().filter(r -> r.userId().equals(String.valueOf(me.getId()))).findFirst().orElseThrow();
        assertEquals(List.of("90010002"), mine.likes());
        assertEquals(List.of("90010003"), mine.dislikes());
        assertEquals(List.of("90020005"), mine.allergies());
        assertEquals(List.of("새우"), mine.customAllergies());
        assertEquals(List.of("마라탕", "떡볶이"), mine.customLikes());
        assertEquals(List.of("고수"), mine.customDislikes());
        var other = out.stream().filter(r -> r.userId().equals(String.valueOf(plain.getId()))).findFirst().orElseThrow();
        assertTrue(other.likes().isEmpty() && other.allergies().isEmpty());
        assertTrue(other.customLikes().isEmpty() && other.customDislikes().isEmpty());

        // Socket 이 읽는 필드 이름
        String body = json.writeValueAsString(mine);
        for (String f : List.of("\"userId\"", "\"menu\"", "\"likes\"", "\"dislikes\"", "\"allergies\"", "\"customAllergies\"",
                "\"customLikes\"", "\"customDislikes\""))
            assertTrue(body.contains(f), body);
    }
}
