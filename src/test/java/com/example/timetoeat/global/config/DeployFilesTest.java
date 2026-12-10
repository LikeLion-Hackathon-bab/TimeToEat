package com.example.timetoeat.global.config;

import static org.assertj.core.api.Assertions.assertThat;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.junit.jupiter.api.Test;

/** 저장소의 배포 파일 점검: root 로 돌지 않고, 내부 서비스 포트를 모든 주소에 열지 않고, guest 계정을 쓰지 않는다. */
class DeployFilesTest {

    @Test
    void 컨테이너는_root가_아닌_사용자로_돈다() throws Exception {
        String dockerfile = Files.readString(Path.of("Dockerfile"));
        Matcher m = Pattern.compile("(?m)^USER\\s+(\\S+)").matcher(dockerfile);
        assertThat(m.find()).as("Dockerfile 에 USER 가 있어야 한다").isTrue();
        assertThat(m.group(1)).doesNotStartWith("root").doesNotStartWith("0");
    }

    @Test
    void JVM은_OOM이_나면_바로_끝난다() throws Exception {
        // 반쯤 고장 난 채 남지 않고 끝나야 restart 정책이 다시 띄운다(RS-3)
        String dockerfile = Files.readString(Path.of("Dockerfile"));
        Matcher m = Pattern.compile("(?m)^ENV\\s+JAVA_TOOL_OPTIONS=\"([^\"]*)\"").matcher(dockerfile);
        assertThat(m.find()).as("Dockerfile 에 JAVA_TOOL_OPTIONS 기본값이 있어야 한다").isTrue();
        assertThat(m.group(1)).contains("-XX:+ExitOnOutOfMemoryError").contains("-Xmx");
    }

    @Test
    void 운영_compose는_nginx_말고는_포트를_로컬에만_연다() throws Exception {
        String compose = Files.readString(Path.of("docker-compose.prod.yml"));
        Matcher m = Pattern.compile("\"(\\d[^\"]*:\\d+)\"").matcher(compose);
        while (m.find()) {
            String p = m.group(1);
            if (p.equals("80:80") || p.equals("443:443")) continue;
            assertThat(p).as("호스트 포트 %s", p).startsWith("127.0.0.1:");
        }
        assertThat(compose).doesNotContain("RABBITMQ_DEFAULT_PASS: guest");
    }
}
