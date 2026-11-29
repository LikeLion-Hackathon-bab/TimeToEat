package com.example.timetoeat.domain.recommendation.service;

import com.example.timetoeat.domain.recommendation.entity.RecentMode;
import com.example.timetoeat.global.util.Sha256;

import java.util.Collection;

/** 같은 조건의 추천 요청을 알아보는 해시. 코드 목록은 정렬·중복 제거 뒤 넣어 순서와 무관하다. */
public final class RecommendationRequestHash {
    private RecommendationRequestHash() {
    }

    public static String of(int topK, RecentMode mode, Collection<String> recentCodes,
                            Collection<String> notInterestedCodes, String tasteRevision) {
        return Sha256.hex("v1|k=" + topK + "|mode=" + mode
                + "|recent=" + join(recentCodes)
                + "|ni=" + join(notInterestedCodes)
                + "|taste=" + (tasteRevision == null ? "" : tasteRevision));
    }

    private static String join(Collection<String> codes) {
        return String.join(",", codes.stream().distinct().sorted().toList());
    }
}
