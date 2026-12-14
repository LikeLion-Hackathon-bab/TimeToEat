package com.example.timetoeat.domain.merchant.service;

import com.example.timetoeat.domain.member.service.WithdrawnPhotoClient;
import com.example.timetoeat.domain.member.service.WithdrawnPhotoClient.OneResult;
import com.example.timetoeat.domain.merchant.entity.OwnerApplication;
import com.example.timetoeat.domain.merchant.entity.OwnerNews;
import com.example.timetoeat.domain.merchant.entity.OwnerNewsStatus;
import com.example.timetoeat.domain.merchant.repository.OwnerApplicationRepository;
import com.example.timetoeat.domain.merchant.repository.OwnerNewsRepository;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.data.domain.PageRequest;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import java.time.Clock;
import java.time.LocalDateTime;
import java.util.Optional;

/**
 * 사장님 웹 기록 정리(#805). 개인정보 처리방침의 보유 기간과 맞춘다.
 * - 사업자등록증 사진: 승인·반려 뒤 30일이 지나면 저장소(S3) 파일을 Socket 으로 지우고 주소를 끊는다.
 *   Socket 이 실패하면 주소를 남겨 다음 주기에 다시 지운다(여러 번 지워도 같다).
 * - 지운 소식(DELETED): 지운 지 30일이 지나면 행을 지운다. 사진은 쓴 사장님이 올린 것이고 다른 곳에서 쓰지 않을 때만 지운다.
 *   운영자가 내린 소식(HIDDEN)은 사장님이 지우거나 탈퇴해 DELETED 가 될 때까지 남는다. 내린 이유·시각은 moderation_action 에 따로 남는다.
 * 탈퇴한 회원의 사진은 회원 폴더째 WithdrawalSweeper 가 지운다.
 * 사진 삭제는 DB 트랜잭션 밖에서 한 장씩 부르고, 성공한 행만 바꾼다.
 */
@Slf4j
@Component
public class OwnerDocumentSweeper {
    public static final int KEEP_DAYS = 30;
    public static final int NEWS_KEEP_DAYS = 30;
    private static final int BATCH = 200;

    private final OwnerApplicationRepository applications;
    private final OwnerNewsRepository news;
    private final WithdrawnPhotoClient photos;
    private final Clock clock;
    private final boolean enabled;

    public OwnerDocumentSweeper(OwnerApplicationRepository applications, OwnerNewsRepository news,
                                WithdrawnPhotoClient photos, Clock clock,
                                @Value("${app.owner.document-sweep-enabled:true}") boolean enabled) {
        this.applications = applications;
        this.news = news;
        this.photos = photos;
        this.clock = clock;
        this.enabled = enabled;
    }

    @Scheduled(initialDelayString = "${app.owner.document-sweep-initial-ms:900000}",
            fixedDelayString = "${app.owner.document-sweep-delay-ms:21600000}")
    public void run() {
        if (!enabled) return;
        try {
            purge();
        } catch (RuntimeException e) {
            log.warn("owner document sweep failed msg={}", e.getMessage());
        }
        try {
            purgeNews();
        } catch (RuntimeException e) {
            log.warn("owner news sweep failed msg={}", e.getMessage());
        }
    }

    /** 주소를 끊은 등록증 수. 저장소 삭제가 실패한 신청은 그대로 두고 다음에 다시 한다. 시험은 이것을 직접 부른다 */
    public int purge() {
        LocalDateTime now = LocalDateTime.now(clock);
        int n = 0;
        for (OwnerApplication a : applications.findCertificatesDue(now.minusDays(KEEP_DAYS), PageRequest.of(0, BATCH))) {
            Optional<String> key = UploadKeys.ofMember(a.getCertificateImageUrl(), a.getMemberId());
            // 본인 폴더가 아닌 예전 주소는 지울 파일을 알 수 없어 주소만 끊는다
            if (key.isPresent() && photos.deleteUpload(a.getMemberId(), key.get()) == OneResult.FAILED) continue;
            n += applications.markCertificatePurged(a.getId(), now);
        }
        if (n > 0) log.info("owner certificate photos purged rows={}", n);
        return n;
    }

    /** 실제로 지운 소식 수. 시험은 이것을 직접 부른다 */
    public int purgeNews() {
        LocalDateTime now = LocalDateTime.now(clock);
        int n = 0;
        for (OwnerNews item : news.findPurgeable(OwnerNewsStatus.DELETED, now.minusDays(NEWS_KEEP_DAYS), PageRequest.of(0, BATCH))) {
            String url = item.getImageUrl();
            Optional<String> key = UploadKeys.ofMember(url, item.getAuthorId());
            if (key.isPresent() && news.countOtherImageUses(url, item.getId()) == 0
                    && photos.deleteUpload(item.getAuthorId(), key.get()) == OneResult.FAILED) continue;
            news.deleteById(item.getId());
            n++;
        }
        if (n > 0) log.info("deleted owner news purged rows={}", n);
        return n;
    }
}
