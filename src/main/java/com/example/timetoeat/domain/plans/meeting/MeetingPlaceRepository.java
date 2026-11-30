package com.example.timetoeat.domain.plans.meeting;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

interface MeetingPlaceRepository extends JpaRepository<MeetingPlace, MeetingPlace.Key> {
    /** 처음 온 값만 남긴다. 같은 결과를 다시 보내도 바뀌지 않는다. */
    @Modifying
    @Query(value = "insert into meeting_place(kind, ref_id, place_id, lat, lng, address, place_url) " +
            "values (:kind, :refId, :placeId, :lat, :lng, :address, :placeUrl) on duplicate key update ref_id = ref_id",
            nativeQuery = true)
    void record(@Param("kind") String kind, @Param("refId") long refId, @Param("placeId") String placeId,
                @Param("lat") double lat, @Param("lng") double lng,
                @Param("address") String address, @Param("placeUrl") String placeUrl);
}
