package com.example.timetoeat.domain.friend.dto.response;

/** 검색 결과·추천 한 줄. 동명이인은 memberId 로 구분하고, 화면은 사진과 함께 아는 친구 수로 구분해 보여 준다. */
public record MemberCardResponse(Long memberId, String nickname, String profileImageUrl,
                                 FriendRelation relation, Long requestId, int mutualFriendCount) {}
