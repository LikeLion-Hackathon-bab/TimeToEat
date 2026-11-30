package com.example.timetoeat.domain.plans.meeting;

import jakarta.persistence.*;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;

/**
 * 확정한 식당의 위치(#470). 밥약 상세 지도에 쓴다.
 * kind: ANNOUNCEMENT(공고, ref_id=post_id) | INVITATION(1:1 초대, invitation_id) | INVITATION_GROUP(그룹, group_id).
 * 처음 저장한 값만 남긴다(결과 저장과 같은 규칙). 좌표가 없던 옛 밥약에는 행이 없다.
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
    @Column(nullable = false) private double lat;
    @Column(nullable = false) private double lng;
    @Column(length = 255) private String address;
    @Column(name = "place_url", length = 512) private String placeUrl;

    public record Key(String kind, Long refId) implements java.io.Serializable {
        public Key() { this(null, null); }
    }
}
