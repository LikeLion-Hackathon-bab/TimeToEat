package com.example.timetoeat.qa;

import com.example.timetoeat.domain.invitation.adap.out.persistence.InvitationEntity;
import com.example.timetoeat.domain.invitation.adap.out.persistence.InvitationRepository;
import com.example.timetoeat.domain.invitation.domain.InvitationStatus;
import com.example.timetoeat.domain.member.entity.MemberEntity;
import com.example.timetoeat.domain.participation.adap.out.persistence.ParticipationEntity;
import com.example.timetoeat.domain.participation.adap.out.persistence.ParticipationRepository;
import com.example.timetoeat.domain.post.domain.Status;
import com.example.timetoeat.global.auth.dto.Oauth2UserInfo;
import com.example.timetoeat.global.auth.model.CustomOauth2User;
import com.example.timetoeat.global.auth.model.Role;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.RequestPostProcessor;

import java.time.LocalDateTime;
import java.time.ZoneId;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.authentication;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** 확정한 장소·식당의 카카오 장소 참조 저장과 상세 응답(#470, #484). 카카오 이름·좌표는 저장하지 않는다. */
@AutoConfigureMockMvc
class MeetingPlaceIT extends QaIntegrationSupport {
    @Autowired MockMvc mvc;
    @Autowired ParticipationRepository participations;
    @Autowired InvitationRepository invitations;

    private RequestPostProcessor as(long memberId) {
        var user = new CustomOauth2User(Oauth2UserInfo.fromJwt(memberId, "qa", "qa@qa.test", Role.ROLE_MEMBER));
        return authentication(new UsernamePasswordAuthenticationToken(user, null, user.getAuthorities()));
    }

    /** 새 Socket 이 보내는 장소 참조(#484). 카카오 이름·좌표는 없다 */
    private static final String REF = "\"restaurantRef\":{\"placeId\":\"123\",\"placeUrl\":\"https://place.map.kakao.com/123\"," +
            "\"query\":\"돈가스\",\"group\":\"FD6\",\"near\":{\"placeId\":\"9\",\"query\":\"구리역\"}}";
    /** 옛 Socket 이 보내던 위치. 좌표·주소는 버리고 ID·장소 페이지만 쓴다 */
    private static final String LEGACY = "\"restaurantPlace\":{\"placeId\":\"123\",\"lat\":37.6033,\"lng\":127.1436," +
            "\"address\":\"경기 구리시 건원대로 34번길 5\",\"placeUrl\":\"https://place.map.kakao.com/123\"}";

    private long[] closedMeal() {
        var owner = member("모집자");
        var friend = member("친구");
        var p = savePost(owner, 1, Status.CLOSED, LocalDateTime.now(), LocalDateTime.now(ZoneId.of("Asia/Seoul")).plusDays(1));
        participations.save(new ParticipationEntity(p, friend));
        return new long[]{p.getId(), owner.getId()};
    }

    private void announcementResult(long id, String json) throws Exception {
        mvc.perform(post("/api/v1/meetings/" + id + "/result").header("X-Room-Key", ROOM_KEY)
                .contentType(MediaType.APPLICATION_JSON).content(json)).andExpect(status().isNoContent());
    }

    @Test
    void refIsStoredOnceAndShownOnlyInDetail() throws Exception {
        long[] meal = closedMeal();
        announcementResult(meal[0], "{\"restaurant\":\"돈가스 식당\"," + REF + "}");
        // 같은 결과를 다른 참조로 다시 보내도 처음 값이 남는다
        announcementResult(meal[0], "{\"restaurant\":\"돈가스 식당\",\"restaurantRef\":{\"placeId\":\"5\",\"query\":\"x\"}}");
        mvc.perform(get("/api/v1/meetings/" + meal[0]).with(as(meal[1])))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.place.placeId").value("123"))
                .andExpect(jsonPath("$.data.place.placeUrl").value("https://place.map.kakao.com/123"))
                .andExpect(jsonPath("$.data.place.restaurantRef.query").value("돈가스"))
                .andExpect(jsonPath("$.data.place.restaurantRef.near.placeId").value("9"))
                .andExpect(jsonPath("$.data.place.locationRef").doesNotExist())
                .andExpect(jsonPath("$.data.restaurantPlace").doesNotExist());
        // 목록은 쿼리를 늘리지 않게 장소를 싣지 않는다
        mvc.perform(get("/api/v1/meetings").with(as(meal[1])))
                .andExpect(jsonPath("$.data[0].place").doesNotExist());
    }

    @Test
    void oldSocketValuesKeepOnlyIdAndLink() throws Exception {
        long[] old = closedMeal();
        announcementResult(old[0], "{\"restaurant\":\"초밥집\"}");
        mvc.perform(get("/api/v1/meetings/" + old[0]).with(as(old[1])))
                .andExpect(jsonPath("$.data.restaurant").value("초밥집"))
                .andExpect(jsonPath("$.data.place").doesNotExist());

        long[] legacy = closedMeal();
        announcementResult(legacy[0], "{\"restaurant\":\"지우개 구리점\"," + LEGACY + "}");
        var row = jdbc.queryForMap("select * from meeting_place where kind='ANNOUNCEMENT' and ref_id=?", legacy[0]);
        assertEquals("123", row.get("place_id"));
        assertEquals("https://place.map.kakao.com/123", row.get("place_url"));
        // 카카오 좌표·주소는 저장하지 않는다(카카오 운영정책)
        org.junit.jupiter.api.Assertions.assertFalse(row.containsKey("lat") && row.get("lat") != null);
        org.junit.jupiter.api.Assertions.assertFalse(row.containsKey("address") && row.get("address") != null);

        long[] bad = closedMeal();
        // 이상한 참조는 버리고 결과는 저장한다(대기실이 닫히지 않게 400을 내지 않는다)
        announcementResult(bad[0], "{\"restaurant\":\"국밥집\",\"restaurantRef\":{\"placeId\":\"javascript:x\"}}");
        assertEquals(0, jdbc.queryForObject("select count(*) from meeting_place where kind='ANNOUNCEMENT' and ref_id=?", Integer.class, bad[0]));
        assertEquals("국밥집", jdbc.queryForObject("select restaurant from confirmed_meeting where post_id=?", String.class, bad[0]));
    }

    @Test
    void conflictingResultDoesNotStoreItsRefAndReturnsTheStoredOne() throws Exception {
        long[] meal = closedMeal();
        announcementResult(meal[0], "{\"restaurant\":\"초밥집\",\"restaurantRef\":{\"placeId\":\"7\",\"query\":\"초밥\"}}");
        mvc.perform(post("/api/v1/meetings/" + meal[0] + "/result").header("X-Room-Key", ROOM_KEY)
                .contentType(MediaType.APPLICATION_JSON).content("{\"restaurant\":\"국밥집\"," + REF + "}"))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.data.restaurant").value("초밥집"))
                .andExpect(jsonPath("$.data.restaurantRef.placeId").value("7"));
        assertEquals("7", jdbc.queryForObject("select place_id from meeting_place where ref_id=?", String.class, meal[0]));
    }

    /** 운영은 ddl-auto=validate 라 db/*.sql 로 표를 만든다. 옛 표에 새 SQL 을 더하면 엔티티가 쓸 수 있는지 본다. */
    @Test
    void migrationSqlMakesATableTheEntityCanUse() throws Exception {
        jdbc.execute("drop table if exists meeting_place");
        for (var file : new String[]{"db/meeting_place.sql", "db/meeting_place_ref.sql", "db/meeting_place_ref.sql"})
            new org.springframework.jdbc.datasource.init.ResourceDatabasePopulator(
                    new org.springframework.core.io.FileSystemResource(file)).execute(jdbc.getDataSource());
        long[] meal = closedMeal();
        announcementResult(meal[0], "{\"restaurant\":\"돈가스 식당\"," + REF + "}");
        mvc.perform(get("/api/v1/meetings/" + meal[0]).with(as(meal[1])))
                .andExpect(jsonPath("$.data.place.restaurantRef.placeId").value("123"));
        var cols = jdbc.queryForList("select column_name from information_schema.columns where table_schema = database() " +
                "and table_name = 'meeting_place'", String.class);
        org.junit.jupiter.api.Assertions.assertTrue(cols.containsAll(java.util.List.of("location_ref", "restaurant_ref")));
        assertEquals("YES", jdbc.queryForObject("select is_nullable from information_schema.columns where table_schema = database() " +
                "and table_name = 'meeting_place' and column_name = 'lat'", String.class));
    }

    @Test
    void invitationRefsAreShownInItsDetail() throws Exception {
        MemberEntity inviter = member("보낸사람"), invitee = member("받은사람");
        long id = invitations.save(new InvitationEntity(null, inviter, invitee, "밥", InvitationStatus.APPROVED, LocalDateTime.now())).getId();
        mvc.perform(post("/api/v1/meetings/invitations/" + id + "/result").header("X-Room-Key", ROOM_KEY)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"meetingAt\":\"2099-12-01T13:00:00+09:00\",\"location\":\"구리역\",\"restaurant\":\"돈가스 식당\"," +
                                "\"locationRef\":{\"placeId\":\"9\",\"query\":\"구리역\"}," + REF + "}"))
                .andExpect(status().isNoContent());
        mvc.perform(get("/api/v1/meetings/invitations/" + id).with(as(invitee.getId())))
                .andExpect(jsonPath("$.data.place.placeId").value("123"))
                .andExpect(jsonPath("$.data.place.locationRef.query").value("구리역"));
        // 같은 번호의 공고 밥약과 섞이지 않는다
        assertEquals(1, jdbc.queryForObject("select count(*) from meeting_place where kind='INVITATION' and ref_id=?", Integer.class, id));
    }
}
