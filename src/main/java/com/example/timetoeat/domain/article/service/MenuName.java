package com.example.timetoeat.domain.article.service;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.text.Normalizer;
import java.util.HexFormat;
import java.util.Locale;
import java.util.Optional;
import java.util.regex.Pattern;

/**
 * 글쓴이가 직접 적은 메뉴 이름을 다듬고, 같은 이름끼리 묶을 키와 코드를 만든다(#454).
 * 직접 적은 메뉴 코드는 "U" + 이름 키의 SHA-256 앞 15자리(16자, meal_log.code 길이)다.
 * 같은 이름("시나몬 와플", "시나몬와플")은 같은 코드라 통계가 이름별로 모이고, 목록 코드(숫자 8자리)와 겹치지 않는다.
 */
public final class MenuName {

    public static final int MAX_LENGTH = 20;
    public static final String CUSTOM_PREFIX = "U";

    // 글자·숫자·공백과 이름에 흔히 쓰는 기호만 받는다. 이모지·제어 문자·꺾쇠는 받지 않는다
    private static final Pattern ALLOWED = Pattern.compile("[\\p{L}\\p{N} &'()+,./·-]+");
    private static final Pattern HAS_LETTER = Pattern.compile(".*[\\p{L}\\p{N}].*");
    private static final Pattern SPACES = Pattern.compile("\\s+");
    // 한글 채움 문자(ㅤ 등)는 글자로 잡히지만 보이지 않는다. 빈 이름 꼼수를 막으려고 같이 지운다
    private static final Pattern INVISIBLE = Pattern.compile("[\\p{Cf}\\p{Cc}\\u115F\\u1160\\u3164\\uFFA0&&[^\\s]]");

    private MenuName() {
    }

    /** 보여 줄 이름. 전각·호환 문자를 펴고(NFKC) 보이지 않는 문자를 지우고 공백을 하나로. 받을 수 없으면 빈 값. */
    public static Optional<String> display(String raw) {
        if (raw == null) return Optional.empty();
        String s = Normalizer.normalize(raw, Normalizer.Form.NFKC);
        s = INVISIBLE.matcher(s).replaceAll("");
        s = SPACES.matcher(s).replaceAll(" ").strip();
        if (s.isEmpty() || s.codePointCount(0, s.length()) > MAX_LENGTH) return Optional.empty();
        if (!ALLOWED.matcher(s).matches() || !HAS_LETTER.matcher(s).matches()) return Optional.empty();
        return Optional.of(s);
    }

    /** 같은 메뉴인지 볼 키. 공백을 빼고 소문자로. 목록 이름·다른 이름 맞춤에도 쓴다. */
    public static String key(String name) {
        String s = Normalizer.normalize(name, Normalizer.Form.NFKC);
        return SPACES.matcher(s).replaceAll("").toLowerCase(Locale.ROOT);
    }

    public static String customCode(String displayName) {
        try {
            byte[] hash = MessageDigest.getInstance("SHA-256").digest(key(displayName).getBytes(StandardCharsets.UTF_8));
            return CUSTOM_PREFIX + HexFormat.of().formatHex(hash).substring(0, 15);
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }

    public static boolean isCustomCode(String code) {
        return code != null && code.startsWith(CUSTOM_PREFIX);
    }
}
