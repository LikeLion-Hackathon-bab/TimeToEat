package com.example.timetoeat.domain.friend.dto.response;

import java.time.LocalDateTime;

/** 요청함 한 줄. memberId 는 상대(받은 요청함이면 보낸 사람, 보낸 요청함이면 받는 사람). */
public record FriendRequestItemResponse(Long requestId, Long memberId, String nickname, String profileImageUrl,
                                        LocalDateTime createdAt, int mutualFriendCount) {}
