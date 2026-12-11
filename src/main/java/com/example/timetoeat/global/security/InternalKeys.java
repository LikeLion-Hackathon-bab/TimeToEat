package com.example.timetoeat.global.security;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;

/**
 * Spring ↔ Socket 서버 간 키(X-Room-Key)를 방향별로 나눈다(RX-6).
 * <ul>
 *   <li>SOCKET_TO_SPRING_KEY: Socket 이 결과 저장을 부를 때 보내고 Spring 이 검사한다.</li>
 *   <li>SPRING_TO_SOCKET_KEY: Spring 이 방 준비·나가기·사진 일괄 삭제를 부를 때 보내고 Socket 이 검사한다.</li>
 * </ul>
 * 새 값이 없으면 예전 ROOM_RESULT_KEY 를 대신 써서 Spring·Socket 코드 배포 순서와 상관없이 그대로 돈다.
 * 새 값을 넣을 때는 받는 쪽을 먼저 다시 띄운다(ops/server/finish-ops.sh split-keys 순서). 보내는 쪽은 새 값이 있으면 바로 그것만 보내기 때문이다.
 * 받는 쪽은 옮기는 동안 ROOM_RESULT_KEY 도 받는다. 두 서버에 새 값을 다 넣은 뒤 ROOM_RESULT_KEY 를 지우면 방향이 완전히 나뉜다.
 */
public final class InternalKeys {

    private InternalKeys() {
    }

    /** 보내는 쪽: 방향별 키가 있으면 그것, 없으면 ROOM_RESULT_KEY. 둘 다 없으면 빈 문자열. */
    public static String outgoing(String directional, String legacy) {
        if (directional != null && !directional.isBlank()) return directional;
        return legacy == null ? "" : legacy;
    }

    /**
     * 받는 쪽: provided 가 방향별 키 또는 ROOM_RESULT_KEY(설정돼 있을 때)와 같은지.
     * 값 대신 SHA-256 을 MessageDigest.isEqual 로 견줘 길이와 내용 모두 시간 차이가 나지 않게 한다.
     * 후보를 모두 본 뒤 답한다(어느 키가 맞았는지 시간으로 드러내지 않게).
     */
    public static boolean matches(String provided, String directional, String legacy) {
        if (provided == null || provided.isEmpty()) return false;
        byte[] got = sha256(provided);
        boolean ok = false;
        for (String key : new String[]{directional, legacy}) {
            if (key == null || key.isBlank()) continue;
            ok |= MessageDigest.isEqual(got, sha256(key));
        }
        return ok;
    }

    /** 받는 쪽에 쓸 수 있는 키가 하나라도 있는지(없으면 모두 403). */
    public static boolean configured(String directional, String legacy) {
        return (directional != null && !directional.isBlank()) || (legacy != null && !legacy.isBlank());
    }

    private static byte[] sha256(String s) {
        try {
            return MessageDigest.getInstance("SHA-256").digest(s.getBytes(StandardCharsets.UTF_8));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }
}
