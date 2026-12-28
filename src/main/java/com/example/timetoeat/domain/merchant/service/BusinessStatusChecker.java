package com.example.timetoeat.domain.merchant.service;

/**
 * 국세청 사업자 상태 조회 자리(#805). 지금은 바깥 서비스를 부르지 않는다.
 * 키를 받아 붙일 때 이 인터페이스를 구현한 빈을 따로 만든다. 결과: ACTIVE(계속), CLOSED(폐업·휴업), UNCHECKED(보지 않음).
 */
public interface BusinessStatusChecker {
    String UNCHECKED = "UNCHECKED";
    String ACTIVE = "ACTIVE";
    String CLOSED = "CLOSED";

    String check(String normalizedBusinessNumber);
}
