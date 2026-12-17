package com.example.timetoeat.domain.merchant.service;

import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/** 국세청 키가 없을 때 쓰는 기본값. 아무 데도 묻지 않고 UNCHECKED 를 준다. 운영자가 등록증 사진으로 확인한다. */
@Configuration
class NoopBusinessStatusChecker {
    @Bean
    @ConditionalOnMissingBean(BusinessStatusChecker.class)
    BusinessStatusChecker businessStatusChecker() {
        return n -> BusinessStatusChecker.UNCHECKED;
    }
}
