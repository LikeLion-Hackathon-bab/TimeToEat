package com.example.timetoeat.domain.article.entity;

/** 글 사진의 메뉴 인식 작업이 어디까지 왔는지. 글쓴이의 선택(MealSuggestionStatus)과 따로 센다. */
public enum MealAnalysisStatus {
    /** 글을 올렸고 인식 차례를 기다린다. */
    PENDING,
    /** 인식 서버에 보냈다. */
    PROCESSING,
    /** 인식이 끝났다. 후보가 없을 수도 있다(음식이 안 보임). */
    SUCCEEDED,
    /** 몇 번 해도 실패했다. 재시도 큐가 켜져 있으면 나중에 SUCCEEDED 로 바뀔 수 있다. */
    FAILED,
    /** 인식하지 않았다(인식 꺼짐, 예전 글). 글쓴이가 직접 고른 경우. */
    SKIPPED;

    /**
     * SUCCEEDED 는 늦게 온 중간 상태(PENDING·PROCESSING·FAILED)로 되돌리지 않는다.
     * FAILED·SKIPPED 는 재시도 큐나 다시 돈 인식이 PROCESSING·SUCCEEDED 로 바꿀 수 있다.
     */
    public boolean canMoveTo(MealAnalysisStatus next) {
        if (this == SUCCEEDED) return next == SUCCEEDED;
        return true;
    }
}
