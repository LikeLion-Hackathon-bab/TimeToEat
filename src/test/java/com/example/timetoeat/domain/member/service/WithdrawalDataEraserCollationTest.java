package com.example.timetoeat.domain.member.service;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * #498: 표 콜레이션(utf8mb4_unicode_ci)과 연결 콜레이션(utf8mb4_0900_ai_ci)이 다르면
 * 회원 번호를 문자로 바꿔 컬럼과 비교하는 문장이 "Illegal mix of collations"로 실패해 탈퇴가 500 이 됐다.
 * 그런 비교는 양쪽에 같은 COLLATE 를 붙여야 한다.
 */
class WithdrawalDataEraserCollationTest {

    @Test void 회원번호를_문자로_바꿔_비교하는_문장은_양쪽_콜레이션을_맞춘다() {
        var casts = WithdrawalDataEraser.STATEMENTS.stream().map(st -> st[1])
                .filter(sql -> sql.contains(":id AS CHAR") || sql.contains("CONVERT(:id"))
                .toList();
        assertThat(casts).isNotEmpty();
        for (String sql : casts) {
            assertThat(sql).doesNotContain("CAST(:id AS CHAR)");
            // 표가 utf8mb3 이면 utf8mb4_bin 을 바로 붙일 수 없다. 컬럼 쪽도 utf8mb4 로 바꾼다
            assertThat(sql).contains("CONVERT(SUBSTRING_INDEX(dedup_key, ':', -1) USING utf8mb4) COLLATE utf8mb4_bin "
                    + "= CONVERT(:id USING utf8mb4) COLLATE utf8mb4_bin");
        }
    }
}
