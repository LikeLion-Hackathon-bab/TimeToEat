package com.example.timetoeat.domain.plans.meeting;

import jakarta.persistence.*;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;

/**
 * 확정한 장소·식당의 카카오 장소 참조(#470, #484). 밥약 상세 지도에 쓴다.
 * kind: ANNOUNCEMENT(공고, ref_id=post_id) | INVITATION(1:1 초대, invitation_id) | INVITATION_GROUP(그룹, group_id).
 * 카카오 이름·주소·좌표는 저장하지 않는다. place_id·place_url 은 확정 식당의 카카오 ID·장소 페이지,
 * location_ref·restaurant_ref 는 다시 찾을 조건(PlaceRef JSON)이다. 처음 저장한 값만 남긴다.
 */
@Entity
@Table(name = "meeting_place")
@IdClass(MeetingPlace.Key.class)
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class MeetingPlace {
    @Id @Column(length = 24) private String kind;
    @Id @Column(name = "ref_id") private Long refId;
    @Column(name = "place_id", length = 64) private String placeId;
    @Column(name = "place_url", length = 512) private String placeUrl;
    @Column(name = "location_ref", length = 2000) private String locationRef;
    @Column(name = "restaurant_ref", length = 2000) private String restaurantRef;

    public record Key(String kind, Long refId) implements java.io.Serializable {
        public Key() { this(null, null); }
    }
}
