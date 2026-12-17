package com.example.timetoeat.domain.merchant.service;

import com.example.timetoeat.domain.merchant.exception.OwnerErrorCode;
import com.example.timetoeat.global.error.exception.CustomException;
import com.example.timetoeat.global.text.DisplayText;

import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 사장님이 쓰는 글 검사(#805). 숨은 문자·방향 바꾸기 문자는 DisplayText 와 같은 기준으로 지우고,
 * 바깥 링크(주소·도메인)는 받지 않는다(광고·피싱 막기). 가게 링크는 카카오 장소 링크 한 칸만 쓴다.
 * 금칙어 목록은 아직 서비스 전체에 없어 여기서도 보지 않는다(신고·운영자 숨김으로 다룬다).
 */
public final class OwnerText {

    public static final int TITLE_MIN = 2;
    public static final int TITLE_MAX = 60;
    public static final int BODY_MAX = 1000;
    public static final int REASON_MAX = 300;

    // http(s)://, www., 흔한 최상위 도메인으로 끝나는 주소(예: abc.com, 가게.kr/x)
    private static final Pattern LINK = Pattern.compile(
            "(?i)(https?://|www\\.|[\\p{L}\\p{N}-]+\\.(com|net|org|kr|co|io|me|ly|gl|link|shop|xyz|info|site|app|biz|kakao)(?![\\p{L}\\p{N}]))");
    private static final Pattern KAKAO_PLACE = Pattern.compile("^https?://place\\.map\\.kakao\\.com/(\\d{1,20})/?$");
    private static final Pattern VISIBLE = Pattern.compile("[\\p{L}\\p{N}]");
    private static final Pattern PHONE = Pattern.compile("^[0-9][0-9-]{7,12}$");

    private OwnerText() {
    }

    public static boolean hasLink(String s) {
        return s != null && LINK.matcher(s).find();
    }

    /** 제목: 한 줄, 2~60자, 링크 없음 */
    public static String title(String raw) {
        String s = DisplayText.bio(raw);
        if (s == null) throw invalid();
        s = s.replace('\n', ' ').strip();
        int len = s.codePointCount(0, s.length());
        if (len < TITLE_MIN || len > TITLE_MAX) throw invalid();
        if (hasLink(s)) throw new CustomException(OwnerErrorCode.LINK_NOT_ALLOWED);
        return s;
    }

    /** 본문: 여러 줄, 1~1000자, 링크 없음 */
    public static String body(String raw) {
        String s = DisplayText.bio(raw);
        if (s == null) throw invalid();
        s = s.strip();
        int len = s.codePointCount(0, s.length());
        if (len < 1 || len > BODY_MAX) throw invalid();
        if (hasLink(s)) throw new CustomException(OwnerErrorCode.LINK_NOT_ALLOWED);
        return s;
    }

    /** 가게 이름: 한 줄, 1~100자, 보이는 글자가 있어야 하고 링크 없음 */
    public static String merchantName(String raw) {
        String s = DisplayText.bio(raw);
        if (s == null) throw invalid();
        s = s.replace('\n', ' ').strip();
        int len = s.codePointCount(0, s.length());
        if (len < 1 || len > 100 || !VISIBLE.matcher(s).find()) throw invalid();
        if (hasLink(s)) throw new CustomException(OwnerErrorCode.LINK_NOT_ALLOWED);
        return s;
    }

    /** 주소: 한 줄, 5~200자 */
    public static String address(String raw) {
        String s = DisplayText.bio(raw);
        if (s == null) throw invalid();
        s = s.replace('\n', ' ').strip();
        int len = s.codePointCount(0, s.length());
        if (len < 5 || len > 200) throw invalid();
        return s;
    }

    /** 전화: 숫자와 하이픈, 9~13자 */
    public static String phone(String raw) {
        String s = raw == null ? "" : raw.strip();
        if (!PHONE.matcher(s).matches() || s.replace("-", "").length() < 8) throw invalid();
        return s;
    }

    /** 카카오 장소 링크. https 로 맞춘 링크와 장소 id 를 준다 */
    public static String[] kakaoPlace(String raw) {
        // 링크는 고르지 않아도 된다(설계 2장). 비우면 id·링크 모두 없음
        if (raw == null || raw.isBlank()) return new String[]{null, null};
        Matcher m = KAKAO_PLACE.matcher(raw == null ? "" : raw.strip());
        if (!m.matches()) throw invalid();
        return new String[]{m.group(1), "https://place.map.kakao.com/" + m.group(1)};
    }

    /** 사유: 비면 null, 300자까지 */
    public static String reason(String raw) {
        if (raw == null) return null;
        String s = DisplayText.bio(raw).strip();
        if (s.isEmpty()) return null;
        if (s.codePointCount(0, s.length()) > REASON_MAX) throw invalid();
        return s;
    }

    private static CustomException invalid() {
        return new CustomException(OwnerErrorCode.INVALID_INPUT);
    }
}
