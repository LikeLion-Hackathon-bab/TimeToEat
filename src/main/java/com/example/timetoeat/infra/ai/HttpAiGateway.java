package com.example.timetoeat.infra.ai;

import com.example.timetoeat.domain.article.entity.MealLog;
import com.example.timetoeat.domain.article.dto.ai.FoodCandidate;
import com.example.timetoeat.domain.article.dto.ai.FoodItem;
import com.example.timetoeat.domain.article.dto.ai.InferenceResultDto;
import tools.jackson.databind.JsonNode;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.core.io.FileSystemResource;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.http.client.MultipartBodyBuilder;
import org.springframework.stereotype.Component;
import org.springframework.web.reactive.function.BodyInserters;
import org.springframework.web.reactive.function.client.WebClient;

import java.time.LocalDateTime;
import java.time.OffsetDateTime;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

@Slf4j
@Component
public class HttpAiGateway implements AiGateway {

    /** 글쓴이에게 보여 줄 후보 수. */
    static final int MAX_CANDIDATES = 3;
    /** meal_log.label 길이와 같다. */
    private static final int MAX_LABEL = 100;

    private final WebClient aiWebClient;
    private final AiProperties props;

    // Lombok 생성자는 필드의 @Qualifier 를 옮기지 않는다(lombok.config 없음). 그러면 @Primary 인
    // defaultWebClient(Socket 용 5초)가 주입된다. 생성자 매개변수에 직접 붙인다.
    public HttpAiGateway(@Qualifier("foodAiWebClient") WebClient aiWebClient, AiProperties props) {
        this.aiWebClient = aiWebClient;
        this.props = props;
    }

    @Override
    public InferenceResultDto inferFoodSync(Long articleId, Long authorId, String imagePath, LocalDateTime mealAtKst) {

        // KST -> OffsetDateTime(+09:00)
        OffsetDateTime mealAtOffset =
                mealAtKst.atZone(ZoneId.of("Asia/Seoul")).toOffsetDateTime();

        props.requireEnabled();
        MultipartBodyBuilder mb = new MultipartBodyBuilder();
        // food-ai(gosua/food-ai:1.3.4) /v1/infer 는 multipart 에 user_id 와 image 를 둘 다 필수로 받는다(FastAPI Form/File).
        // 이전에는 image 만 보내 422(Field required: user_id)로 실패해 meal_log 가 한 건도 저장되지 않았다.
        mb.part("user_id", String.valueOf(authorId));
        mb.part("image", new FileSystemResource(imagePath));

        long started = System.nanoTime();
        int[] failedStatus = {0};
        JsonNode root;
        int http;
        try {
            ResponseEntity<JsonNode> res = aiWebClient.post()
                    .uri(props.getFoodBaseUrl() + "/v1/infer")
                    .header("X-AI-KEY", props.getOutboundKey())
                    .contentType(MediaType.MULTIPART_FORM_DATA)
                    .accept(MediaType.APPLICATION_JSON)
                    .body(BodyInserters.fromMultipartData(mb.build()))
                    .retrieve()
                    .onStatus(s -> s.is4xxClientError() || s.is5xxServerError(),
                            resp -> resp.bodyToMono(String.class).defaultIfEmpty("").flatMap(msg -> {
                                // 실패 줄은 ai_call 로그가 남긴다(주소·회원 id 없이). 본문은 원인을 볼 때만(DEBUG, 앞 200자)
                                int code = resp.statusCode().value();
                                failedStatus[0] = code;
                                log.debug("AI infer error body articleId={}: {}", articleId,
                                        msg.length() > 200 ? msg.substring(0, 200) : msg);
                                // 400·413·415·422 는 요청 모양이나 사진이 틀렸다는 뜻이라 다시 보내도 같다.
                                // 401·403·404 는 키·주소 설정이 틀렸을 때도 나오고 408·429 는 잠깐 뒤에 될 수 있어 지금처럼 다시 해 본다.
                                boolean sameAgain = code == 400 || code == 413 || code == 415 || code == 422;
                                return reactor.core.publisher.Mono.error(sameAgain
                                        ? new AiRequestRejectedException("http " + code)
                                        : new AiHttpFailureException(code));
                            })
                    )
                    .toEntity(JsonNode.class)
                    .block();
            root = res == null ? null : res.getBody();
            http = res == null ? 0 : res.getStatusCode().value();
        } catch (RuntimeException e) {
            AiCallLog.failed("food", "infer", e, failedStatus[0], AiCallLog.msSince(started), articleId);
            throw e;
        }

        var pick = selectBestDetection(root);
        List<FoodCandidate> candidates = topCandidates(root);
        String modelVersion = modelVersion(root);
        AiCallLog.ok("food", "infer", http, AiCallLog.msSince(started), modelVersion, articleId,
                InferenceResultDto.UNKNOWN_CODE.equals(pick.code) ? null : pick.code,
                candidates.size(), arraySize(root, "items"));

        // DTO로 변환 (timestamp=mealAtOffset)
        return InferenceResultDto.builder()
                .code(pick.code).label(pick.label).confidence(pick.confidence).timestamp(mealAtOffset)
                .candidates(candidates)
                .modelVersion(modelVersion)
                .items(foodItems(root))
                .build();
    }

    /** food-clip 이 돌려준 model_version. 없거나 비었거나 너무 길면(열 120자) null. 예전 food-ai 는 이 필드가 없다. */
    static String modelVersion(JsonNode root) {
        JsonNode v = root == null ? null : root.get("model_version");
        if (v == null || !v.isString()) return null;
        String s = v.asString().trim();
        return s.isEmpty() || s.length() > InferenceResultDto.MAX_MODEL_VERSION ? null : s;
    }

    private static Integer arraySize(JsonNode root, String field) {
        JsonNode a = root == null ? null : root.get(field);
        return a != null && a.isArray() ? a.size() : 0;
    }

    static class Det {
        String code, label; double confidence;
        Det(String c, String l, double conf) { code = c; label = l; confidence = conf; }
    }

    /**
     * food-ai 가 스스로 정한 decided 만 쓴다. decided 는 음식 후보 신뢰도가 0.5 이상이거나
     * 배경(00000000)과 차이가 작을 때만 채워진다. 비어 있으면 "모름"(00000000)으로 돌려주고
     * 호출부가 저장하지 않는다(InferenceResultDto.isFood).
     * 예전에는 candidates[0], 그다음 all_detections 의 배경까지 골라 식별불가·오답이 식사 기록에 남았다.
     * 실사진 398장 측정: 예전 규칙은 정답 27%·식별불가 37%·오답 35%, decided 만 쓰면 정답 22%·오답 17%·저장 안 함 62%.
     */
    static Det selectBestDetection(JsonNode root) {
        JsonNode decided = root == null ? null : root.get("decided");
        if (decided != null && decided.isObject()) {
            String code = decided.path("code").asText("");
            if (!code.isBlank() && !InferenceResultDto.UNKNOWN_CODE.equals(code)) {
                return new Det(code,
                        decided.path("label").asText(code),
                        decided.path("confidence").asDouble(0.0));
            }
        }
        return new Det(InferenceResultDto.UNKNOWN_CODE, "식별불가", 0.0);
    }

    /**
     * candidates[] 에서 글쓴이가 고를 후보를 꺼낸다. 식별불가(00000000)와 빈 코드는 빼고,
     * 같은 코드는 신뢰도가 높은 쪽만 남긴 뒤 신뢰도 순으로 최대 3개.
     * decided 가 이 안에 없으면 가장 낮은 후보를 빼고 decided 를 맨 앞에 둔다(지금 기록된 메뉴도 고를 수 있게).
     */
    static List<FoodCandidate> topCandidates(JsonNode root) {
        if (root == null) return List.of();
        Map<String, FoodCandidate> byCode = new LinkedHashMap<>();
        JsonNode arr = root.get("candidates");
        if (arr != null && arr.isArray()) {
            for (JsonNode n : arr) {
                FoodCandidate c = toCandidate(n);
                if (c == null) continue;
                byCode.merge(c.code(), c, (a, b) -> a.confidence() >= b.confidence() ? a : b);
            }
        }
        List<FoodCandidate> sorted = new ArrayList<>(byCode.values());
        sorted.sort(Comparator.comparingDouble(FoodCandidate::confidence).reversed());
        List<FoodCandidate> top = new ArrayList<>(sorted.subList(0, Math.min(MAX_CANDIDATES, sorted.size())));

        FoodCandidate decided = toCandidate(root.get("decided"));
        if (decided != null && top.stream().noneMatch(c -> c.code().equals(decided.code()))) {
            if (top.size() == MAX_CANDIDATES) top.remove(top.size() - 1);
            top.add(0, decided);
        }
        return List.copyOf(top);
    }

    /** 사진 속 메뉴 여러 개로 받을 수 있는 수. food-clip 은 최대 4개를 준다. 더 와도 앞에서부터 이만큼만 쓴다. */
    static final int MAX_ITEMS = 5;

    /**
     * items[](사진에서 찾은 메뉴 여러 개)를 꺼낸다. 옛 인식 서버처럼 없거나 배열이 아니면 빈 목록.
     * 음식 코드(8자리, 식별불가 아님)만 남기고, 같은 코드는 신뢰도가 높은 쪽만 둔다. bbox 는 쓰지 않는다.
     */
    static List<FoodItem> foodItems(JsonNode root) {
        JsonNode arr = root == null ? null : root.get("items");
        if (arr == null || !arr.isArray()) return List.of();
        Map<String, FoodItem> byCode = new LinkedHashMap<>();
        for (JsonNode n : arr) {
            FoodCandidate c = toCandidate(n);
            if (c == null || !InferenceResultDto.isFoodCode(c.code())) continue;
            FoodItem item = new FoodItem(c.code(), c.label(), c.confidence(), n.path("main").asBoolean(false));
            byCode.merge(item.code(), item, (a, b) -> a.confidence() >= b.confidence() ? a : b);
            if (byCode.size() >= MAX_ITEMS) break;
        }
        return List.copyOf(byCode.values());
    }

    private static FoodCandidate toCandidate(JsonNode n) {
        if (n == null || !n.isObject()) return null;
        String code = n.path("code").asText("").trim();
        if (code.isEmpty() || code.length() > 16 || InferenceResultDto.UNKNOWN_CODE.equals(code)) return null;
        String label = n.path("label").asText("").trim();
        if (label.isEmpty()) label = code;
        if (label.length() > MAX_LABEL) label = label.substring(0, MAX_LABEL);
        double conf = MealLog.inferredConfidence(n.path("confidence").asDouble(0.0));
        return new FoodCandidate(code, label, conf);
    }

    @Deprecated
    public void requestInference(Long articleId, Long userId, String imageUrl,
                                 java.time.OffsetDateTime mealAtKst, String callbackUrl) {
        throw new UnsupportedOperationException("Use inferFoodSync(...) instead.");
    }
}
