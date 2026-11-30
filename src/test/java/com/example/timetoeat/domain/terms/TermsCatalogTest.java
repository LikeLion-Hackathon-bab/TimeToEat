package com.example.timetoeat.domain.terms;

import com.example.timetoeat.domain.terms.entity.TermsType;
import com.example.timetoeat.domain.terms.service.TermsCatalog;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

/** 모든 약관에 지금 버전 본문 파일이 있다. 버전을 올리고 파일을 빠뜨리면 여기서 실패한다. */
class TermsCatalogTest {
    @Test
    void everyTermsHasContentForItsVersion() {
        var list = new TermsCatalog().current();
        assertEquals(TermsType.values().length, list.size());
        list.forEach(t -> assertFalse(t.content().isBlank(), t.type()));
        var policy = list.stream().filter(t -> t.type().equals("PRIVACY_POLICY")).findFirst().orElseThrow();
        assertFalse(policy.consent());
        // 보호책임자 연락처가 채워져 있고 자리 표시 문구가 남아 있지 않다
        assertTrue(policy.content().contains("ysew61@gmail.com"));
        assertFalse(policy.content().contains("이 자리에 적어요"));
        assertEquals(3, list.stream().filter(t -> t.required()).count());
    }
}
