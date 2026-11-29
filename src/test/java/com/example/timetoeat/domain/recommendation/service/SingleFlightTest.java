package com.example.timetoeat.domain.recommendation.service;

import org.junit.jupiter.api.Test;

import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.*;

/** 같은 key 동시 10번 → 일은 1번, 나머지 9번은 그 결과(또는 예외)를 같이 받는다. 끝나면 다음 호출은 새로 한다. */
class SingleFlightTest {
    private final SingleFlight<String, Integer> flight = new SingleFlight<>(Duration.ofSeconds(5));

    private List<Future<SingleFlight.Outcome<Integer>>> fire(int n, String key, CountDownLatch release, AtomicInteger calls,
                                                             RuntimeException failWith) throws Exception {
        var pool = Executors.newFixedThreadPool(n);
        var start = new CountDownLatch(1);
        List<Future<SingleFlight.Outcome<Integer>>> fs = new ArrayList<>();
        for (int i = 0; i < n; i++) fs.add(pool.submit(() -> {
            start.await();
            return flight.run(key, () -> {
                calls.incrementAndGet();
                try {
                    release.await(5, TimeUnit.SECONDS);
                } catch (InterruptedException e) {
                    throw new IllegalStateException(e);
                }
                if (failWith != null) throw failWith;
                return 42;
            });
        }));
        start.countDown();
        // 모두 들어와 기다리게 한 뒤 풀어 준다
        Thread.sleep(300);
        release.countDown();
        pool.shutdown();
        return fs;
    }

    @Test
    void concurrentCallsShareOneExecution() throws Exception {
        var calls = new AtomicInteger();
        var fs = fire(10, "k", new CountDownLatch(1), calls, null);
        int shared = 0;
        for (var f : fs) {
            var o = f.get(10, TimeUnit.SECONDS);
            assertEquals(42, o.value());
            if (o.shared()) shared++;
        }
        assertEquals(1, calls.get());
        assertEquals(9, shared);
        assertEquals(0, flight.inFlight(), "끝나면 key 를 지운다");

        flight.run("k", () -> calls.incrementAndGet());
        assertEquals(2, calls.get(), "끝난 뒤 호출은 새로 한다");
    }

    @Test
    void failureReachesEveryWaiterAndIsNotRemembered() throws Exception {
        var calls = new AtomicInteger();
        var boom = new IllegalStateException("down");
        var fs = fire(5, "k", new CountDownLatch(1), calls, boom);
        for (var f : fs) {
            var ex = assertThrows(ExecutionException.class, () -> f.get(10, TimeUnit.SECONDS));
            assertSame(boom, ex.getCause());
        }
        assertEquals(1, calls.get());
        assertEquals(7, flight.run("k", () -> 7).value());
    }

    @Test
    void differentKeysRunSeparately() {
        assertFalse(flight.run("a", () -> 1).shared());
        assertFalse(flight.run("b", () -> 2).shared());
    }
}
