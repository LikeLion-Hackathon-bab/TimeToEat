package com.example.timetoeat.domain.terms.dto.response;

/** 약관 하나. consent=false 면 보기만 하는 문서(개인정보 처리방침). */
public record TermsResponse(String type, String title, boolean required, boolean consent,
                            String version, String content) {
}
