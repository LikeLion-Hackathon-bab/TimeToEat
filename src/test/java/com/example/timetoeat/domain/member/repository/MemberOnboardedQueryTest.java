package com.example.timetoeat.domain.member.repository;

import com.example.timetoeat.domain.member.entity.MemberEntity;
import com.example.timetoeat.global.auth.model.Role;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.data.jpa.test.autoconfigure.DataJpaTest;
import org.springframework.boot.jdbc.test.autoconfigure.AutoConfigureTestDatabase;
import org.springframework.data.domain.PageRequest;
import org.springframework.jdbc.core.JdbcTemplate;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/** #500: 검색·추천 쿼리는 가입(온보딩)을 마친 회원만 고른다. H2(MySQL 모드)에서 쿼리를 실제로 돌린다. */
@DataJpaTest(properties = {
        "spring.datasource.url=jdbc:h2:mem:onboarded;MODE=MySQL;DATABASE_TO_LOWER=TRUE;DB_CLOSE_DELAY=-1",
        "spring.jpa.properties.hibernate.dialect=org.hibernate.dialect.H2Dialect",
        "spring.jpa.hibernate.ddl-auto=create-drop",
        "spring.jpa.show-sql=false",
        "spring.datasource.driver-class-name=org.h2.Driver",
        "spring.datasource.username=sa",
        "spring.datasource.password=",
})
@AutoConfigureTestDatabase(replace = AutoConfigureTestDatabase.Replace.NONE)
class MemberOnboardedQueryTest {
    @Autowired MemberJpaRepository members;
    @Autowired JdbcTemplate jdbc;

    private MemberEntity member(String name) {
        return members.saveAndFlush(MemberEntity.builder().username(name).email(name + "@qa.test").role(Role.ROLE_MEMBER).build());
    }

    private void withProfileRow(MemberEntity m) {
        jdbc.update("insert into member_preference_profile (member_id, revision, created_at, updated_at) values (?, 0, now(), now())", m.getId());
    }

    private void withPreferenceOnly(MemberEntity m) {
        jdbc.update("insert into food_code (code, label, created_at, updated_at) values ('99990001', '시험', now(), now())");
        jdbc.update("insert into member_food_preference (member_id, food_code, type) values (?, '99990001', 'LIKE')", m.getId());
    }

    @Test void 가입을_마친_회원만_고른다() {
        var me = member("나");
        var done = member("밥친구가");
        var prefOnly = member("밥친구나");
        var unfinished = member("밥친구다");
        withProfileRow(done);
        withPreferenceOnly(prefOnly);

        var found = members.searchByUsername(me.getId(), "밥친구", "밥친구%", "%밥친구%", PageRequest.of(0, 20));
        assertThat(found).extracting(MemberEntity::getId).containsExactly(done.getId(), prefOnly.getId());

        assertThat(members.findOnboardedIds(List.of(done.getId(), prefOnly.getId(), unfinished.getId())))
                .containsExactlyInAnyOrder(done.getId(), prefOnly.getId());
    }
}
