package com.example.timetoeat.domain.article.entity;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class MealLogConfidenceTest {

    @Test
    void inferredConfidenceStaysBelowConfirmed() {
        assertEquals(MealLog.MAX_INFERRED_CONFIDENCE, MealLog.inferredConfidence(1.0));
        assertEquals(MealLog.MAX_INFERRED_CONFIDENCE, MealLog.inferredConfidence(3.0));
        assertTrue(MealLog.inferredConfidence(1.0) < MealLog.CONFIRMED_CONFIDENCE);
        assertEquals(0.73, MealLog.inferredConfidence(0.73));
        assertEquals(0.0, MealLog.inferredConfidence(-0.2));
        assertEquals(0.0, MealLog.inferredConfidence(Double.NaN));
    }
}
