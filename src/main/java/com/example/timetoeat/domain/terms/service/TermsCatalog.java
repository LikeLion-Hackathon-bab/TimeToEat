package com.example.timetoeat.domain.terms.service;

import com.example.timetoeat.domain.terms.dto.response.TermsResponse;
import com.example.timetoeat.domain.terms.entity.TermsType;
import org.springframework.core.io.ClassPathResource;
import org.springframework.stereotype.Component;

import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;

/**
 * 지금 약관 목록과 본문. 본문은 resources/terms/{종류}-{버전}.txt 에 있다.
 * 버전을 올릴 때는 새 파일을 더하고 TermsType 의 버전을 바꾼다(옛 파일은 남겨 두어 언제 무엇에 동의했는지 볼 수 있게).
 */
@Component
public class TermsCatalog {

    private final Map<TermsType, String> contents = new EnumMap<>(TermsType.class);

    public TermsCatalog() {
        for (TermsType type : TermsType.values()) {
            contents.put(type, read(type));
        }
    }

    public List<TermsResponse> current() {
        return Arrays.stream(TermsType.values())
                .map(t -> new TermsResponse(t.name(), t.getTitle(), t.isRequired(), t.isConsent(),
                        t.getVersion(), contents.get(t)))
                .toList();
    }

    private static String read(TermsType type) {
        String path = "terms/" + type.name().toLowerCase() + "-" + type.getVersion() + ".txt";
        try (InputStream in = new ClassPathResource(path).getInputStream()) {
            return new String(in.readAllBytes(), StandardCharsets.UTF_8).strip();
        } catch (IOException e) {
            // 본문이 빠진 채로 뜨면 동의를 받을 수 없다. 서버를 띄우지 않는다.
            throw new UncheckedIOException("약관 본문 없음: " + path, e);
        }
    }
}
