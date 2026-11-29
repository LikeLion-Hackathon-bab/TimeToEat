package com.example.timetoeat.domain.member.dto.request;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.PositiveOrZero;
import jakarta.validation.constraints.Size;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;

@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class UpdateProfileRequest {

    @NotBlank
    @Size(max = 50)
    private String userName;

    @Size(max = 512)
    private String profileImageUrl;

    @Size(max = 150)
    private String bio;  // 소개글 (nullable)

    /**
     * 화면이 읽은 내 정보 버전(프로필 상세 version). 서버 값과 다르면 409 PROFILE_VERSION_CONFLICT.
     * 비우면 확인하지 않는다(버전을 모르는 옛 화면).
     */
    @PositiveOrZero
    private Long version;

    /**
     * 화면이 읽은 취향 버전(프로필 상세 preferenceRevision). 이름·소개를 저장하기 전에 취향도 바뀌지 않았는지 같이 본다.
     * 내 정보 수정 화면은 프로필과 취향을 차례로 저장하므로, 취향 충돌을 뒤늦게 알면 프로필만 저장된다. 비우면 확인하지 않는다.
     */
    @PositiveOrZero
    private Long preferenceRevision;
}
