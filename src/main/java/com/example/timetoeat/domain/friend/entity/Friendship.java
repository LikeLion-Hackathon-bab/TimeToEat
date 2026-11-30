package com.example.timetoeat.domain.friend.entity;

import jakarta.persistence.*;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;

import java.time.LocalDateTime;

/**
 * 친구 요청을 수락해서 맺은 친구 관계. 두 회원 id를 작은 쪽·큰 쪽으로 한 행에 둔다.
 * 추천 코드로 맺은 친구(referral_code)와 함께 FriendDirectory 가 친구의 출처로 쓴다.
 * 친구를 끊으면 이 행은 두고 friend_unlink 에 쌍을 남긴다(추천 코드 친구와 같은 방식). 다시 수락하면 끊은 기록을 지운다.
 */
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
@Entity
@Table(name = "friendship",
        indexes = @Index(name = "idx_friendship_high", columnList = "member_high_id"))
public class Friendship {

    @EmbeddedId
    private FriendUnlink.Pair id;

    @Column(name = "created_at", nullable = false)
    private LocalDateTime createdAt;
}
