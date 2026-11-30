package com.example.timetoeat.global.config;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.Arrays;
import org.junit.jupiter.api.Test;

/**
 * build.gradle 에서 올린 라이브러리가 실제 실행 클래스패스에 그 버전 이상으로 들어갔는지 본다.
 * Boot 를 올리거나 ext 값을 지우다가 취약 버전으로 돌아가면 여기서 실패한다.
 */
class DependencyVersionFloorTest {

    @Test
    void tomcat() {
        assertAtLeast(org.apache.catalina.util.ServerInfo.getServerNumber(), "11.0.27");
    }

    @Test
    void jackson() throws Exception {
        assertAtLeast(tools.jackson.databind.cfg.PackageVersion.VERSION.toString(), "3.1.8");
        // Jackson 2 는 jjwt-jackson 이 실행할 때만 쓴다(runtimeOnly). 컴파일 경로에 없어 이름으로 읽는다
        assertAtLeast(runtimeVersion("com.fasterxml.jackson.databind.cfg.PackageVersion"), "2.21.9");
        assertAtLeast(runtimeVersion("com.fasterxml.jackson.core.json.PackageVersion"), "2.21.9");
    }

    @Test
    void netty() {
        String v = io.netty.util.Version.identify().get("netty-handler").artifactVersion();
        assertAtLeast(v, "4.2.20");
    }

    @Test
    void rabbitClient() {
        assertAtLeast(com.rabbitmq.client.impl.ClientVersion.VERSION, "5.38.0");
    }

    private static String runtimeVersion(String className) throws Exception {
        return Class.forName(className).getField("VERSION").get(null).toString();
    }

    private static void assertAtLeast(String actual, String floor) {
        assertThat(compare(actual, floor))
                .as("%s 는 %s 이상이어야 한다", actual, floor)
                .isGreaterThanOrEqualTo(0);
    }

    private static int compare(String a, String b) {
        int[] x = nums(a), y = nums(b);
        for (int i = 0; i < Math.max(x.length, y.length); i++) {
            int p = i < x.length ? x[i] : 0, q = i < y.length ? y[i] : 0;
            if (p != q) return Integer.compare(p, q);
        }
        return 0;
    }

    private static int[] nums(String v) {
        return Arrays.stream(v.split("[^0-9]+")).filter(s -> !s.isEmpty()).limit(4).mapToInt(Integer::parseInt).toArray();
    }
}
