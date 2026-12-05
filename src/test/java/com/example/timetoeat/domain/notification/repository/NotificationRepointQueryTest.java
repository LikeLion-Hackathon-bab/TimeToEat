package com.example.timetoeat.domain.notification.repository;

import com.example.timetoeat.domain.notification.entity.Notification;
import com.example.timetoeat.domain.notification.entity.NotificationType;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.data.jpa.test.autoconfigure.DataJpaTest;
import org.springframework.boot.jdbc.test.autoconfigure.AutoConfigureTestDatabase;

import java.time.LocalDateTime;

import static org.assertj.core.api.Assertions.assertThat;

/** #502: 합친 알림의 주소 바꾸기. 읽은 뒤 주소가 그대로일 때만 바꾸고 다시 안 읽음으로 둔다. H2(MySQL 모드)에서 쿼리를 실제로 돌린다. */
@DataJpaTest(properties = {
        "spring.datasource.url=jdbc:h2:mem:repoint;MODE=MySQL;DATABASE_TO_LOWER=TRUE;DB_CLOSE_DELAY=-1",
        "spring.jpa.properties.hibernate.dialect=org.hibernate.dialect.H2Dialect",
        "spring.jpa.hibernate.ddl-auto=create-drop",
        "spring.jpa.show-sql=false",
        "spring.datasource.driver-class-name=org.h2.Driver",
        "spring.datasource.username=sa",
        "spring.datasource.password=",
})
@AutoConfigureTestDatabase(replace = AutoConfigureTestDatabase.Replace.NONE)
class NotificationRepointQueryTest {
    @Autowired NotificationRepository repo;

    @Test
    void repointsOnlyWhenTheOldUrlStillMatches() {
        var n = Notification.builder().receiverId(2L).type(NotificationType.INVITATION_SENT)
                .title("식사 초대가 도착했어요").body("b").url("/read-invitation/7").dedupKey("INVITATION_SENT:1:2:h").build();
        n.markRead(LocalDateTime.now());
        long id = repo.saveAndFlush(n).getId();

        assertThat(repo.repoint(id, "/read-invitation/6", "/read-invitation/8")).isZero();
        assertThat(repo.repoint(id, "/read-invitation/7", "/read-invitation/8")).isEqualTo(1);

        var after = repo.findByDedupKey("INVITATION_SENT:1:2:h").orElseThrow();
        assertThat(after.getUrl()).isEqualTo("/read-invitation/8");
        assertThat(after.isRead()).isFalse();
        assertThat(after.getReadAt()).isNull();
    }
}
