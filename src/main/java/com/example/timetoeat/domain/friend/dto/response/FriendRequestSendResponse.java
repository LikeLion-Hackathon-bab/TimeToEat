package com.example.timetoeat.domain.friend.dto.response;

/** created=false 면 같은 요청이 이미 대기 중이었다(연속 클릭). */
public record FriendRequestSendResponse(Long requestId, String status, boolean created) {}
