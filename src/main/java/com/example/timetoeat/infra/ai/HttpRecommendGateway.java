package com.example.timetoeat.infra.ai;

import com.example.timetoeat.domain.recommendation.dto.MenuRecommendationResponse;
import tools.jackson.databind.JsonNode;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.stereotype.Component;
import org.springframework.web.reactive.function.client.WebClient;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;

/**
 * 요청 본문은 Socket(menu.service.ts getMenuRecommendation)·기획 문서 §8.7 과 같은 계약:
 * { user_ids:[String], exclude_days, top_k, exclude_menus:[{code}] }. 응답 recommendations[].{code,label,group_score,reasons},
 * per_user[].excluded_codes.
 * <p>추천 서버는 식사 기록을 갖고 있지 않다. 최근 먹은 코드는 exclude_menus 로 보내야 빠진다(Socket 도 그렇게 한다).
 */
@Slf4j
@Component
public class HttpRecommendGateway implements RecommendGateway {

    /** 추천 서버가 돌려주는 음식 아닌 분류. Socket menu-candidates.ts 와 같은 목록. */
    private static final Set<String> NOT_FOOD_CODES = Set.of("00000000", "00000001", "00000002", "15011018", "15011019", "spoon");
    private static final Set<String> NOT_FOOD_LABELS = Set.of("식별불가", "숟가락");
    private static final Pattern NOT_FOOD_LABEL = Pattern.compile("^(blank|test)\\s*\\d*$", Pattern.CASE_INSENSITIVE);

    /** 걸러질 수 있는 수(음식 아닌 분류 6 + 이름 없는 메뉴)보다 넉넉한 여유분. */
    private static final int SPARE = 10;

    private final WebClient aiWebClient;
    private final AiProperties props;

    // HttpAiGateway 와 같은 이유로 @Qualifier 를 생성자에 둔다(필드에 두면 @Primary 클라이언트가 들어온다).
    public HttpRecommendGateway(@Qualifier("aiWebClient") WebClient aiWebClient, AiProperties props) {
        this.aiWebClient = aiWebClient;
        this.props = props;
    }

    @Override
    public MenuRecommendationResponse recommendForMember(Long memberId, int excludeDays, int topK, List<String> recentCodes) {
        props.requireEnabled();
        List<String> recent = recentCodes == null ? List.of() : recentCodes;
        long started = System.nanoTime();
        ResponseEntity<JsonNode> res;
        try {
            res = aiWebClient.post()
                    .uri(props.getRecoBaseUrl() + "/v1/recommend")
                    .header("X-AI-KEY", props.getOutboundKey())
                    .contentType(MediaType.APPLICATION_JSON)
                    .accept(MediaType.APPLICATION_JSON)
                    .bodyValue(Map.of(
                            "user_ids", List.of(String.valueOf(memberId)),
                            "exclude_days", excludeDays,
                            // 음식 아닌 분류와 이름 없는 메뉴를 걸러도 topK 개가 남게 넉넉히 더 받는다
                            "top_k", topK + SPARE,
                            "exclude_menus", recent.stream().map(c -> Map.of("code", c)).toList()))
                    .retrieve()
                    .toEntity(JsonNode.class)
                    .block();
        } catch (RuntimeException e) {
            AiCallLog.failed("reco", "recommend", e, 0, AiCallLog.msSince(started), null);
            throw e;
        }
        JsonNode root = res == null ? null : res.getBody();
        JsonNode recs = root == null ? null : root.get("recommendations");
        AiCallLog.ok("reco", "recommend", res == null ? 0 : res.getStatusCode().value(), AiCallLog.msSince(started),
                HttpAiGateway.modelVersion(root), null, null, recs != null && recs.isArray() ? recs.size() : 0, null);
        return parse(root, topK, recent);
    }

    static MenuRecommendationResponse parse(JsonNode root, int topK, List<String> recentCodes) {
        List<MenuRecommendationResponse.Item> items = new ArrayList<>();
        Set<String> recent = Set.copyOf(recentCodes);
        Set<String> excluded = new LinkedHashSet<>(recentCodes);
        if (root != null) {
            for (JsonNode r : root.path("recommendations")) {
                if (items.size() >= topK) break;
                String code = r.path("code").asText(null);
                String label = r.path("label").asText("").trim();
                if (label.isBlank() || isNotFood(code, label)) continue;
                if (code != null && recent.contains(code)) continue; // 서버가 빼지 않고 돌려줘도 보여 주지 않는다
                List<String> reasons = new ArrayList<>();
                r.path("reasons").forEach(x -> reasons.add(x.asText()));
                JsonNode score = r.has("group_score") ? r.get("group_score") : r.get("score");
                items.add(new MenuRecommendationResponse.Item(
                        code, label,
                        score == null || score.isNull() ? null : score.asDouble(), reasons));
            }
            for (JsonNode u : root.path("per_user")) {
                u.path("excluded_codes").forEach(c -> excluded.add(c.asText()));
            }
        }
        return new MenuRecommendationResponse(items, new ArrayList<>(excluded));
    }

    private static boolean isNotFood(String code, String label) {
        // 이름이 코드 그대로인 것은 이름 없는 메뉴다(Socket 과 같은 규칙)
        return (code != null && (NOT_FOOD_CODES.contains(code) || code.equals(label)))
                || NOT_FOOD_LABELS.contains(label) || NOT_FOOD_LABEL.matcher(label).matches();
    }
}
