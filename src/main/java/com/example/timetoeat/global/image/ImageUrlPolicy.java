package com.example.timetoeat.global.image;

import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.core.env.Environment;
import org.springframework.core.env.Profiles;
import org.springframework.stereotype.Component;

import java.net.URI;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;

/**
 * 사진 주소 허용 규칙(게시물 사진·프로필 사진 저장, AI 사진 내려받기 공통).
 *
 * https 이고, 호스트가 있고, 사용자 정보(user@)가 없어야 한다. 허용 호스트 목록(app.ai.image-allowed-hosts,
 * 환경값 AI_IMAGE_ALLOWED_HOSTS: CloudFront 도메인과 S3 버킷 호스트, 쉼표 목록)이 있으면 그 호스트만 받는다.
 * 목록이 비면 https 주소는 모두 받는다(운영에서는 시작할 때 WARN). 사설 주소 차단(DNS)은 내려받을 때만 한다.
 */
@Slf4j
@Component
public class ImageUrlPolicy {
    private final List<String> allowedHosts;

    public ImageUrlPolicy(@Value("${app.ai.image-allowed-hosts:}") String allowedHosts) {
        this.allowedHosts = allowedHosts == null ? List.of()
                : Arrays.stream(allowedHosts.split(",")).map(String::trim)
                        .map(h -> h.toLowerCase(Locale.ROOT)).filter(h -> !h.isEmpty()).toList();
    }

    public List<String> allowedHosts() { return allowedHosts; }

    /** 허용하면 파싱한 URI, 아니면 null. */
    public URI parseAllowed(String url) {
        URI uri;
        try {
            uri = url == null ? null : URI.create(url.trim());
        } catch (IllegalArgumentException e) {
            return null;
        }
        if (uri == null || !"https".equalsIgnoreCase(uri.getScheme()) || uri.getHost() == null || uri.getRawUserInfo() != null) {
            return null;
        }
        if (!allowedHosts.isEmpty() && !allowedHosts.contains(uri.getHost().toLowerCase(Locale.ROOT))) return null;
        return uri;
    }

    public boolean isAllowed(String url) { return parseAllowed(url) != null; }

    @EventListener(ApplicationReadyEvent.class)
    void warnWhenOpenInProd(ApplicationReadyEvent event) {
        Environment env = event.getApplicationContext().getEnvironment();
        if (allowedHosts.isEmpty() && env.acceptsProfiles(Profiles.of("prod"))) {
            log.warn("AI_IMAGE_ALLOWED_HOSTS 가 비어 있다. 게시물·프로필 사진 주소를 https 인지만 확인한다. "
                    + "CloudFront 도메인과 S3 버킷 호스트를 쉼표로 넣는다.");
        }
    }
}
