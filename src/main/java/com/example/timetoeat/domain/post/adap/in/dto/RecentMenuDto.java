package com.example.timetoeat.domain.post.adap.in.dto;

import java.util.List;

/**
 * 방을 만들 때 Socket 에 보내는 참여자별 정보. menu 는 최근 72시간 식사(제외 단계),
 * 나머지는 온보딩·프로필 음식 취향이다. Socket 은 알레르기 메뉴를 투표 후보에서 빼고
 * 좋아하는 종류를 위로 올린다. 코드는 food_code(9001xxxx 음식 종류, 9002xxxx 재료 묶음).
 */
public record RecentMenuDto(
    String userId,
    List<MenuItemDto> menu,
    List<String> likes,
    List<String> dislikes,
    List<String> allergies,
    /* 직접 입력한 알레르기 글자 */
    List<String> customAllergies,
    /* 직접 입력한 좋아하는 음식 글자 */
    List<String> customLikes,
    /* 직접 입력한 싫어하는 음식 글자 */
    List<String> customDislikes
) {
    public RecentMenuDto(String userId, List<MenuItemDto> menu) {
        this(userId, menu, List.of(), List.of(), List.of(), List.of(), List.of(), List.of());
    }
}
