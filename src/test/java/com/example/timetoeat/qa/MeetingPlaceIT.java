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
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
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

/** 확정한 식당 위치 저장과 상세 응답(#470). */
@AutoConfigureMockMvc
class MeetingPlaceIT extends QaIntegrationSupport {
    @Autowired MockMvc mvc;
    @Autowired ParticipationRepository participations;
    @Autowired InvitationRepository invitations;

    private RequestPostProcessor as(long memberId) {
        var user = new CustomOauth2User(Oauth2UserInfo.fromJwt(memberId, "qa", "qa@qa.test", Role.ROLE_MEMBER));
        return authentication(new UsernamePasswordAuthenticationToken(user, null, user.getAuthorities()));
    }

    private static final String PLACE = "\"restaurantPlace\":{\"placeId\":\"123\",\"lat\":37.6033,\"lng\":127.1436," +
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
    void placeIsStoredOnceAndShownOnlyInDetail() throws Exception {
        long[] meal = closedMeal();
        announcementResult(meal[0], "{\"restaurant\":\"지우개 구리점\"," + PLACE + "}");
        // 같은 결과를 다른 좌표로 다시 보내도 처음 값이 남는다
        announcementResult(meal[0], "{\"restaurant\":\"지우개 구리점\",\"restaurantPlace\":{\"lat\":37.5,\"lng\":127.0}}");
        mvc.perform(get("/api/v1/meetings/" + meal[0]).with(as(meal[1])))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.restaurantPlace.placeId").value("123"))
                .andExpect(jsonPath("$.data.restaurantPlace.lat").value(37.6033))
                .andExpect(jsonPath("$.data.restaurantPlace.lng").value(127.1436))
                .andExpect(jsonPath("$.data.restaurantPlace.address").value("경기 구리시 건원대로 34번길 5"))
                .andExpect(jsonPath("$.data.restaurantPlace.placeUrl").value("https://place.map.kakao.com/123"));
        // 목록은 쿼리를 늘리지 않게 위치를 싣지 않는다
        mvc.perform(get("/api/v1/meetings").with(as(meal[1])))
                .andExpect(jsonPath("$.data[0].restaurantPlace").doesNotExist());
    }

    @Test
    void oldSocketWithoutPlaceAndBadValuesStillSaveTheResult() throws Exception {
        long[] old = closedMeal();
        announcementResult(old[0], "{\"restaurant\":\"초밥집\"}");
        mvc.perform(get("/api/v1/meetings/" + old[0]).with(as(old[1])))
                .andExpect(jsonPath("$.data.restaurant").value("초밥집"))
                .andExpect(jsonPath("$.data.restaurantPlace").doesNotExist());

        long[] bad = closedMeal();
        // 한국 밖 좌표는 버리고 결과는 저장한다(대기실이 닫히지 않게 400을 내지 않는다)
        announcementResult(bad[0], "{\"restaurant\":\"국밥집\",\"restaurantPlace\":{\"lat\":0,\"lng\":0}}");
        assertEquals(0, jdbc.queryForObject("select count(*) from meeting_place where kind='ANNOUNCEMENT' and ref_id=?", Integer.class, bad[0]));
        assertEquals("국밥집", jdbc.queryForObject("select restaurant from confirmed_meeting where post_id=?", String.class, bad[0]));

        long[] script = closedMeal();
        // 링크로 쓰는 주소는 http(s)만 받는다
        announcementResult(script[0], "{\"restaurant\":\"분식집\",\"restaurantPlace\":{\"lat\":37.5,\"lng\":127.0,\"placeUrl\":\"javascript:alert(1)\"}}");
        mvc.perform(get("/api/v1/meetings/" + script[0]).with(as(script[1])))
                .andExpect(jsonPath("$.data.restaurantPlace.lat").value(37.5))
                .andExpect(jsonPath("$.data.restaurantPlace.placeUrl").doesNotExist());
    }

    @Test
    void conflictingResultDoesNotStoreItsPlace() throws Exception {
        long[] meal = closedMeal();
        announcementResult(meal[0], "{\"restaurant\":\"초밥집\"}");
        mvc.perform(post("/api/v1/meetings/" + meal[0] + "/result").header("X-Room-Key", ROOM_KEY)
                .contentType(MediaType.APPLICATION_JSON).content("{\"restaurant\":\"국밥집\"," + PLACE + "}"))
                .andExpect(status().isConflict());
        assertEquals(0, jdbc.queryForObject("select count(*) from meeting_place where ref_id=?", Integer.class, meal[0]));
    }

    /** 운영은 ddl-auto=validate 라 db/meeting_place.sql 로 표를 만든다. 그 SQL 이 엔티티와 맞는 표를 만드는지 본다. */
    @Test
    void migrationSqlCreatesATableTheEntityCanUse() throws Exception {
        jdbc.execute("drop table if exists meeting_place");
        var sql = new org.springframework.jdbc.datasource.init.ResourceDatabasePopulator(
                new org.springframework.core.io.FileSystemResource("db/meeting_place.sql"));
        sql.execute(jdbc.getDataSource());
        sql.execute(jdbc.getDataSource()); // 여러 번 실행해도 된다
        long[] meal = closedMeal();
        announcementResult(meal[0], "{\"restaurant\":\"지우개 구리점\"," + PLACE + "}");
        mvc.perform(get("/api/v1/meetings/" + meal[0]).with(as(meal[1])))
                .andExpect(jsonPath("$.data.restaurantPlace.address").value("경기 구리시 건원대로 34번길 5"));
        assertEquals(java.util.List.of("kind", "ref_id", "place_id", "lat", "lng", "address", "place_url"),
                jdbc.queryForList("select column_name from information_schema.columns where table_schema = database() " +
                        "and table_name = 'meeting_place' order by ordinal_position", String.class));
    }

    @Test
    void invitationPlaceIsShownInItsDetail() throws Exception {
        MemberEntity inviter = member("보낸사람"), invitee = member("받은사람");
        long id = invitations.save(new InvitationEntity(null, inviter, invitee, "밥", InvitationStatus.APPROVED, LocalDateTime.now())).getId();
        mvc.perform(post("/api/v1/meetings/invitations/" + id + "/result").header("X-Room-Key", ROOM_KEY)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"meetingAt\":\"2099-12-01T13:00:00+09:00\",\"location\":\"공릉역\",\"restaurant\":\"지우개 구리점\"," + PLACE + "}"))
                .andExpect(status().isNoContent());
        mvc.perform(get("/api/v1/meetings/invitations/" + id).with(as(invitee.getId())))
                .andExpect(jsonPath("$.data.restaurantPlace.placeId").value("123"));
        // 같은 번호의 공고 밥약과 섞이지 않는다
        assertEquals(1, jdbc.queryForObject("select count(*) from meeting_place where kind='INVITATION' and ref_id=?", Integer.class, id));
    }
}
