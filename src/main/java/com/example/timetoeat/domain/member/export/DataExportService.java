package com.example.timetoeat.domain.member.export;

import com.example.timetoeat.global.error.exception.CustomException;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.*;
import java.time.format.DateTimeFormatter;

/**
 * 내 정보 내려받기(개인정보 보호법 제35조 열람). 데이터가 작아 요청 즉시 READY 로 두고,
 * 파일은 내려받을 때 DB에서 만든다. 공개 주소는 만들지 않고 로그인한 본인만 내려받는다.
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class DataExportService {
    public static final Duration VALID_FOR = Duration.ofHours(24);
    public static final int DAILY_LIMIT = 3;
    private static final DateTimeFormatter FILE_DATE = DateTimeFormatter.ofPattern("yyyyMMdd");

    private final DataExportRequestRepository requests;
    private final RecentLoginVerifier reauth;
    private final DataExportFileBuilder builder;
    private final ObjectMapper objectMapper;
    private final Clock clock;

    public record ExportFile(String filename, byte[] body) {}

    @Transactional
    public DataExportOverviewResponse overview(Long memberId, String refreshToken) {
        LocalDateTime now = LocalDateTime.now(clock);
        DataExportResponse latest = requests.findFirstByMemberIdOrderByRequestedAtDescIdDesc(memberId)
                .map(r -> { r.refreshStatus(now); return DataExportResponse.of(r); })
                .orElse(null);
        return new DataExportOverviewResponse(!reauth.recentlyLoggedIn(memberId, refreshToken), latest);
    }

    /** 만료 안 된 요청이 있으면 그것을 다시 준다. 새로 만드는 것만 하루(한국 날짜) 횟수에 센다. */
    @Transactional
    public DataExportResponse request(Long memberId, String refreshToken) {
        if (!reauth.recentlyLoggedIn(memberId, refreshToken)) throw new CustomException(DataExportErrorCode.REAUTH_REQUIRED);
        requests.lockMember(memberId);
        LocalDateTime now = LocalDateTime.now(clock);
        var active = requests.findFirstByMemberIdAndStatusAndExpiresAtAfterOrderByRequestedAtDescIdDesc(
                memberId, DataExportStatus.READY, now);
        if (active.isPresent()) return DataExportResponse.of(active.get());

        LocalDateTime startOfDay = now.toLocalDate().atStartOfDay();
        if (requests.countByMemberIdAndRequestedAtGreaterThanEqual(memberId, startOfDay) >= DAILY_LIMIT) {
            throw new CustomException(DataExportErrorCode.EXPORT_DAILY_LIMIT);
        }
        DataExportRequest saved = requests.save(new DataExportRequest(memberId, now, now.plus(VALID_FOR)));
        log.info("내 정보 내려받기 요청 member={} request={}", memberId, saved.getId());
        return DataExportResponse.of(saved);
    }

    @Transactional
    public DataExportResponse get(Long memberId, Long id) {
        DataExportRequest r = requests.findByIdAndMemberId(id, memberId)
                .orElseThrow(() -> new CustomException(DataExportErrorCode.EXPORT_NOT_FOUND));
        r.refreshStatus(LocalDateTime.now(clock));
        return DataExportResponse.of(r);
    }

    /**
     * 파일을 만들고 접근 기록(횟수·마지막 시각)을 남긴다. 같은 트랜잭션에서 읽어 한 시점의 내용이 된다.
     * 만료되면 상태만 EXPIRED 로 저장하고 410 을 준다.
     */
    @Transactional(noRollbackFor = CustomException.class)
    public ExportFile download(Long memberId, Long id) {
        DataExportRequest r = requests.findByIdAndMemberIdForUpdate(id, memberId)
                .orElseThrow(() -> new CustomException(DataExportErrorCode.EXPORT_NOT_FOUND));
        ZonedDateTime now = ZonedDateTime.now(clock);
        r.refreshStatus(now.toLocalDateTime());
        if (r.getStatus() == DataExportStatus.EXPIRED) throw new CustomException(DataExportErrorCode.EXPORT_EXPIRED);

        r.recordDownload(now.toLocalDateTime());
        byte[] body;
        try {
            body = objectMapper.writerWithDefaultPrettyPrinter()
                    .writeValueAsBytes(builder.build(memberId, now.toOffsetDateTime()));
        } catch (JsonProcessingException e) {
            throw new IllegalStateException("내려받기 파일을 만들지 못했습니다.", e);
        }
        log.info("내 정보 내려받기 member={} request={} count={}", memberId, id, r.getDownloadCount());
        return new ExportFile("babmukdang-my-data-" + now.format(FILE_DATE) + ".json", body);
    }
}
