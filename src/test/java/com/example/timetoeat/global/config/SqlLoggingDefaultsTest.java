package com.example.timetoeat.global.config;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.config.YamlPropertiesFactoryBean;
import org.springframework.core.io.ClassPathResource;

import java.util.Properties;

import static org.junit.jupiter.api.Assertions.*;

/** 운영 기본 설정은 쿼리를 표준 출력(show-sql)과 DEBUG 로그로 두 번 남기지 않는다. */
class SqlLoggingDefaultsTest {

    private static Properties load(String file) {
        var f = new YamlPropertiesFactoryBean();
        f.setResources(new ClassPathResource(file));
        return f.getObject();
    }

    @Test void showSqlIsOff() {
        assertEquals("false", load("application.yml").getProperty("spring.jpa.show-sql"));
        assertNull(load("application-prod.yml").getProperty("spring.jpa.show-sql"));
    }

    @Test void sqlLoggerIsNotDebugByDefault() {
        assertEquals("${SQL_LOG_LEVEL:info}", load("application.yml").getProperty("logging.level.org.hibernate.SQL"));
        assertNull(load("application-prod.yml").getProperty("logging.level.org.hibernate.SQL"),
                "운영 프로필이 기본값을 다시 debug 로 덮지 않는다");
    }
}
