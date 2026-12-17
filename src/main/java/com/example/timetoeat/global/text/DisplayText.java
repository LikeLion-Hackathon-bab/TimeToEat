package com.example.timetoeat.global.text;

import java.text.Normalizer;
import java.util.Optional;
import java.util.regex.Pattern;

/**
 * 남에게 보이는 글(닉네임·소개)에서 보이지 않거나 화면을 흔드는 문자를 다룬다.
 * 닉네임은 알림·채팅·공고 목록에 그대로 붙어 나가서, 줄바꿈이나 방향 바꾸기 문자가 들어가면
 * "OO님이 …" 문장이 뒤집히거나 다른 줄처럼 보인다. 0폭 문자·한글 채움 문자만으로 된 이름은 빈 이름처럼 보인다.
 */
public final class DisplayText {

    /** member.username 열 길이 */
    public static final int NAME_MAX_LENGTH = 50;

    // 제어 문자(줄바꿈 포함), 서식 문자(방향 바꾸기 U+202A~202E·U+2066~2069·0폭 문자 등), 줄·문단 구분자, 한글 채움 문자.
    // 0폭 이음(U+200D)은 가족·직업 이모지를 만드는 데 쓰여 남긴다(보이는 글자가 꼭 있어야 하므로 그것만으로는 통과하지 못한다)
    private static final Pattern NAME_FORBIDDEN =
            Pattern.compile("[\\p{Cc}\\p{Cf}\\p{Zl}\\p{Zp}\\u115F\\u1160\\u3164\\uFFA0\\u2800&&[^\\u200D]]");
    // 소개는 여러 줄을 쓸 수 있어 줄바꿈만 남기고 같은 문자를 지운다
    private static final Pattern BIO_FORBIDDEN =
            Pattern.compile("[\\p{Cc}\\p{Cf}\\p{Zl}\\p{Zp}\\u115F\\u1160\\u3164\\uFFA0\\u2800&&[^\\n\\u200D]]");
    private static final Pattern VISIBLE = Pattern.compile("[\\p{L}\\p{N}\\p{S}\\p{P}]");
    // 결합 문자를 한 글자 위에 끝없이 쌓으면 위아래 줄을 덮는다. 실제 언어는 3개를 넘지 않는다
    private static final Pattern MARK_PILE = Pattern.compile("\\p{M}{4,}");

    private DisplayText() {
    }

    /**
     * 닉네임으로 쓸 수 있으면 다듬은 값(NFC, 앞뒤 공백 제거), 아니면 빈 값.
     * 숨은 문자는 지우지 않고 거절한다. 조용히 지우면 사용자가 본 이름과 저장된 이름이 달라진다.
     */
    public static Optional<String> name(String raw) {
        if (raw == null) return Optional.empty();
        String s = Normalizer.normalize(raw, Normalizer.Form.NFC).strip();
        if (s.isEmpty() || s.codePointCount(0, s.length()) > NAME_MAX_LENGTH) return Optional.empty();
        if (NAME_FORBIDDEN.matcher(s).find() || MARK_PILE.matcher(s).find()) return Optional.empty();
        if (!VISIBLE.matcher(s).find()) return Optional.empty();
        return Optional.of(s);
    }

    /** 카카오에서 받은 닉네임. 쓸 수 없는 문자를 지운 뒤에도 쓸 수 없으면 기본 이름. */
    public static String nameOrDefault(String raw, String fallback) {
        if (raw == null) return fallback;
        String s = NAME_FORBIDDEN.matcher(Normalizer.normalize(raw, Normalizer.Form.NFC)).replaceAll("");
        s = MARK_PILE.matcher(s).replaceAll("");
        if (s.codePointCount(0, s.length()) > NAME_MAX_LENGTH) s = s.substring(0, s.offsetByCodePoints(0, NAME_MAX_LENGTH));
        return name(s).orElse(fallback);
    }

    /** 소개 글. 줄바꿈은 두고 숨은 문자·방향 바꾸기 문자는 지우고, 쌓인 결합 문자는 줄인다. */
    public static String bio(String raw) {
        if (raw == null) return null;
        String s = BIO_FORBIDDEN.matcher(Normalizer.normalize(raw, Normalizer.Form.NFC)).replaceAll("");
        return MARK_PILE.matcher(s).replaceAll("");
    }
}
