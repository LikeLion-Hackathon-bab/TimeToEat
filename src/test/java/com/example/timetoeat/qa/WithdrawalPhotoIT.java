package com.example.timetoeat.qa;

import com.example.timetoeat.domain.member.service.WithdrawalSweeper;
import com.example.timetoeat.domain.member.service.WithdrawnPhotoClient;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.test.context.bean.override.mockito.MockitoBean;

import java.time.LocalDateTime;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.*;

/** 탈퇴 회원 사진 원본 삭제(#457): 정리가 끝나고 2시간 뒤에 맡기고, 실패하면 다음 주기에 다시 한다. */
class WithdrawalPhotoIT extends QaIntegrationSupport {
    @Autowired WithdrawalSweeper sweeper;
    @MockitoBean WithdrawnPhotoClient photos;
    // 스위퍼는 KST 시계로 비교한다. JVM 시간대와 상관없이 같은 기준으로 넣는다.
    private static final java.time.ZoneId KST = java.time.ZoneId.of("Asia/Seoul");

    private long withdrawn(LocalDateTime at, boolean cleaned) {
        long id = member("사진탈퇴").getId();
        jdbc.update("insert into member_withdrawal (member_id, withdrawn_at, cleanup_done_at, cleanup_attempts, kakao_attempts, photos_attempts) "
                + "values (?, ?, ?, 0, 0, 0)", id, at, cleaned ? at : null);
        return id;
    }

    private LocalDateTime deletedAt(long id) {
        return jdbc.queryForObject("select photos_deleted_at from member_withdrawal where member_id=?", LocalDateTime.class, id);
    }

    @Test
    void deletesAfterDelayAndRetriesOnFailure() {
        long old = withdrawn(LocalDateTime.now(KST).minusHours(3), true);
        long fresh = withdrawn(LocalDateTime.now(KST).minusMinutes(30), true);
        when(photos.deleteUploads(anyLong())).thenReturn(true);
        when(photos.deleteUploads(old)).thenReturn(false, true);

        sweeper.sweep();
        assertNull(deletedAt(old));
        assertEquals(1, jdbc.queryForObject("select photos_attempts from member_withdrawal where member_id=?", Integer.class, old));

        sweeper.sweep();
        assertNotNull(deletedAt(old));
        // 2시간이 안 된 탈퇴는 아직 건드리지 않는다(늦게 올라오는 파일까지 지우려고)
        verify(photos, never()).deleteUploads(fresh);
        assertNull(deletedAt(fresh));

        sweeper.sweep();
        verify(photos, times(2)).deleteUploads(old);
    }
}
