package com.example.timetoeat.domain.article.entity;

import com.example.timetoeat.domain.article.dto.ai.FoodCandidate;
import tools.jackson.core.JacksonException;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.DeserializationFeature;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.json.JsonMapper;
import jakarta.persistence.AttributeConverter;
import jakarta.persistence.Converter;

import java.util.List;

/** meal_suggestion.candidates_json 열 ↔ 후보 목록. 형식은 [{"code","label","confidence"}]. */
@Converter
public class MealSuggestionCandidatesConverter implements AttributeConverter<List<FoodCandidate>, String> {

    // 나중에 후보에 필드가 늘어도 예전 서버가 읽다가 실패하지 않게 모르는 필드는 버린다
    private static final ObjectMapper MAPPER = JsonMapper.builder()
            .disable(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES)
            .build();
    private static final TypeReference<List<FoodCandidate>> TYPE = new TypeReference<>() {};

    @Override
    public String convertToDatabaseColumn(List<FoodCandidate> attribute) {
        try {
            return MAPPER.writeValueAsString(attribute == null ? List.of() : attribute);
        } catch (JacksonException e) {
            throw new IllegalArgumentException("candidates to json failed", e);
        }
    }

    @Override
    public List<FoodCandidate> convertToEntityAttribute(String dbData) {
        if (dbData == null || dbData.isBlank()) return List.of();
        try {
            return List.copyOf(MAPPER.readValue(dbData, TYPE));
        } catch (JacksonException e) {
            throw new IllegalArgumentException("candidates_json parse failed", e);
        }
    }
}
