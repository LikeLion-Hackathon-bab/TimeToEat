package com.example.timetoeat.global.config;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.config.YamlPropertiesFactoryBean;
import org.springframework.core.io.ClassPathResource;

import java.util.Properties;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

/** 요청 내내 DB 연결을 잡지 않도록 open-in-view 를 끈다. 운영 프로필이 다시 켜지 않는다. */
class OpenInViewDefaultsTest {

    private static Properties load(String file) {
        var f = new YamlPropertiesFactoryBean();
        f.setResources(new ClassPathResource(file));
        return f.getObject();
    }

    @Test void openInViewIsOff() {
        assertEquals("false", load("application.yml").getProperty("spring.jpa.open-in-view"));
        assertNull(load("application-prod.yml").getProperty("spring.jpa.open-in-view"));
    }
}
