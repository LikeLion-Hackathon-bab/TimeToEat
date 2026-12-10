package com.example.timetoeat.global.image;

import java.net.URI;
import java.util.regex.Pattern;

/**
 * 업로드 사진 주소의 경로 규칙. Socket 이 서명하는 키는 articles/{회원번호}/... 와 profiles/{회원번호}/... 두 가지이고
 * CDN 도메인 하나가 둘 다 내보낸다. 글 사진(#302)과 프로필 사진이 같이 쓴다.
 */
public final class UploadPaths {
    private UploadPaths() {}

    public enum Kind { ARTICLES, PROFILES }

    /** 업로드 경로의 종류와 올린 회원 번호. */
    public record Owner(Kind kind, long memberId) {
        public boolean is(Kind expected, Long me) {
            return kind == expected && me != null && memberId == me;
        }
    }

    // 경로 어디에 있든 articles|profiles/{숫자}/ 를 찾는다(버킷 이름 같은 앞 경로가 붙어도 놓치지 않게)
    private static final Pattern UPLOAD_PATH = Pattern.compile("(?:^|/)(articles|profiles)/(\\d{1,18})/");
    // 점·빗금·역빗금을 퍼센트로 감싼 것(%2e, %2f, %5c). 브라우저가 경로 구분으로 다시 풀 수 있다.
    private static final Pattern ENCODED_SEPARATOR = Pattern.compile("(?i)%(2e|2f|5c)");

    /** 경로가 그대로 읽히는 모양인지. ., .. 조각, 빈 조각(//), 역빗금, 감싼 점·빗금이 있으면 false. */
    public static boolean isCanonicalPath(URI uri) {
        String raw = uri.getRawPath();
        if (raw == null || raw.isEmpty()) return true;
        if (raw.contains("\\") || raw.contains("//") || ENCODED_SEPARATOR.matcher(raw).find()) return false;
        for (String segment : raw.split("/", -1)) {
            if (segment.equals(".") || segment.equals("..")) return false;
        }
        return true;
    }

    /**
     * 업로드 경로면 그 종류와 회원 번호, 아니면 null. isCanonicalPath 를 통과한 주소에만 쓴다.
     * 저장소는 %61 같은 글자를 풀어서 파일을 찾으므로 푼 경로에서 본다.
     * %2e·%2f·%5c 는 앞에서 막았으니 풀어도 / 나 . 이 새로 생기지 않는다.
     * 처음 나온 것을 본다. 앞에 붙는 것은 버킷 이름뿐이라 처음 나온 것이 실제 키의 시작이다.
     */
    public static Owner ownerOf(URI uri) {
        String path = uri.getPath();
        if (path == null) return null;
        var m = UPLOAD_PATH.matcher(path);
        if (!m.find()) return null;
        return new Owner(m.group(1).equals("articles") ? Kind.ARTICLES : Kind.PROFILES, Long.parseLong(m.group(2)));
    }
}
