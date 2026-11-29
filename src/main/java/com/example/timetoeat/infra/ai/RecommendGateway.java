package com.example.timetoeat.infra.ai;

import com.example.timetoeat.domain.recommendation.dto.MenuRecommendationResponse;

import java.util.List;

public interface RecommendGateway {
    /**
     * AI 추천 서버 POST {reco-base-url}/v1/recommend 를 한 명(user_ids=[memberId])으로 호출한다.
     * recentCodes = 최근 먹은 음식 코드. 추천 서버는 식사 기록을 갖고 있지 않아 이 값을 exclude_menus 로 넘겨야 빠진다.
     */
    MenuRecommendationResponse recommendForMember(Long memberId, int excludeDays, int topK, List<String> recentCodes);
}
