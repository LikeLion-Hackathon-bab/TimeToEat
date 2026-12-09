package com.example.timetoeat.qa;

import com.example.timetoeat.global.auth.jwt.JwtService;
import com.example.timetoeat.global.error.GlobalErrorCode;
import com.example.timetoeat.global.error.exception.CustomException;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * 새 refresh 쿠키(r1)와 유예 중인 옛 쿠키(r0)로 동시에 갱신해도 DB 교착(1213)이 나지 않는다(#630).
 * 예전에는 r0 요청이 없는 토큰을 잠금 조회하며 색인 구간을 잠그고 행을 기다렸고, r1 요청은 행을 잠근 채
 * 색인에 새 값을 넣으려다 그 구간을 기다려 10번 중 8~9번 교착이 났다. 실제 MySQL 에서 돈다(QA_IT=1).
 */
class RefreshConcurrentRotateIT extends QaIntegrationSupport {
    private static final int ROUNDS = 20;

    @Autowired JwtService jwtService;
    @Autowired PlatformTransactionManager txManager;

    /** 갱신 한 번의 결과. 성공이면 받은 refresh 토큰, 401 이면 "401", 그 밖의 예외면 예외 이름과 메시지. */
    private static String outcome(Future<String> f) throws Exception {
        return f.get(30, TimeUnit.SECONDS);
    }

    private Callable<String> reissue(String cookie, CountDownLatch start) {
        return () -> {
            start.await();
            try {
                return jwtService.reissue(cookie).getRefreshToken();
            } catch (CustomException e) {
                return e.getBaseError() == GlobalErrorCode.INVALID_REFRESH_TOKEN ? "401" : "custom:" + e.getMessage();
            } catch (RuntimeException e) {
                return "error:" + e.getClass().getSimpleName() + ":" + e.getMessage();
            }
        };
    }

    private int rows(long memberId) {
        return jdbc.queryForObject("select count(*) from refresh_token where member_id = ?", Integer.class, memberId);
    }

    /** cookies 를 동시에 보내고 결과를 모은다. */
    private List<String> race(List<String> cookies) throws Exception {
        ExecutorService pool = Executors.newFixedThreadPool(cookies.size());
        try {
            CountDownLatch start = new CountDownLatch(1);
            List<Future<String>> futures = new ArrayList<>();
            for (String c : cookies) futures.add(pool.submit(reissue(c, start)));
            start.countDown();
            List<String> out = new ArrayList<>();
            for (Future<String> f : futures) out.add(outcome(f));
            return out;
        } finally {
            pool.shutdownNow();
        }
    }

    @Test
    void newAndPreviousCookieTogetherNeverDeadlock() throws Exception {
        List<String> failures = new ArrayList<>();
        for (int i = 0; i < ROUNDS; i++) {
            var m = member("동시갱신" + i);
            String r0 = new TransactionTemplate(txManager).execute(s -> jwtService.issueForMember(m.getId())).getRefreshToken();
            String r1 = jwtService.reissue(r0).getRefreshToken(); // r0 은 이제 유예 중인 바로 앞 토큰

            List<String> out = race(List.of(r1, r0));
            String byNew = out.get(0), byOld = out.get(1);
            out.stream().filter(s -> s.startsWith("error:") || s.startsWith("custom:"))
                    .forEach(s -> failures.add("round " + m.getId() + " " + s));
            if (failures.isEmpty()) {
                // 지금 토큰(r1)은 언제나 회전에 성공한다
                assertThat(byNew).isNotIn("401", r0, r1);
                // r0 이 먼저 처리되면 r1 을 다시 받고, r1 회전 뒤에 오면 두 번 전 토큰이라 401 이다. 어느 쪽도 행을 지우지 않는다
                assertThat(byOld).isIn(r1, "401");
                assertThat(rows(m.getId())).isEqualTo(1);
                // 회전한 새 토큰은 계속 쓸 수 있다
                assertThat(jwtService.reissue(byNew).getRefreshToken()).isNotBlank();
            }
        }
        assertThat(failures).as("교착·잠금 실패 없이 끝나야 한다").isEmpty();
    }

    /** 탭 여럿: 새 쿠키 둘과 옛 쿠키 둘이 한꺼번에 와도 교착이 없고 기기 행은 하나로 남는다. */
    @Test
    void manyTabsMixingNewAndPreviousCookieNeverDeadlock() throws Exception {
        List<String> failures = new ArrayList<>();
        for (int i = 0; i < ROUNDS / 2; i++) {
            var m = member("여러탭갱신" + i);
            String r0 = new TransactionTemplate(txManager).execute(s -> jwtService.issueForMember(m.getId())).getRefreshToken();
            String r1 = jwtService.reissue(r0).getRefreshToken();

            List<String> out = race(List.of(r1, r0, r1, r0));
            out.stream().filter(s -> s.startsWith("error:") || s.startsWith("custom:"))
                    .forEach(s -> failures.add("round " + m.getId() + " " + s));
            assertThat(rows(m.getId())).isEqualTo(1);
        }
        assertThat(failures).as("교착·잠금 실패 없이 끝나야 한다").isEmpty();
    }
}
