package com.example.timetoeat.domain.plans.meeting;

import java.util.Arrays;

/**
 * 약속을 취소한 사람이 고르는 짧은 이유(D-12). 함께하는 사람에게 가는 취소 알림 끝에 붙는다.
 * 자유 입력은 받지 않는다(욕설·개인정보 거르기와 탈퇴 때 지우기가 필요해진다). 저장하지 않고 알림 문구에만 쓴다.
 */
public enum CancelNote {
    SCHEDULE("갑자기 일정이 생겼어요"),
    HEALTH("몸이 좋지 않아요"),
    PLACE_TIME("장소나 시간이 맞지 않아요"),
    PEOPLE("함께할 사람이 줄었어요");

    private final String text;

    CancelNote(String text) { this.text = text; }

    public String text() { return text; }

    /** 모르는 값·빈 값은 이유 없음(null). 이유 때문에 취소가 실패하지 않게 한다 */
    public static CancelNote parse(String raw) {
        if (raw == null || raw.isBlank()) return null;
        return Arrays.stream(values()).filter(n -> n.name().equalsIgnoreCase(raw.strip())).findFirst().orElse(null);
    }
}
