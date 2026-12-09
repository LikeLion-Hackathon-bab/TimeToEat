package com.example.timetoeat.global.util;

import org.junit.jupiter.api.Test;

import java.util.Optional;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;

import static org.junit.jupiter.api.Assertions.*;

class EvictableTtlCacheTest {
    private final AtomicLong now = new AtomicLong(1_000);
    private final AtomicInteger reads = new AtomicInteger();

    private Optional<String> load(String value) {
        reads.incrementAndGet();
        return Optional.ofNullable(value);
    }

    @Test
    void keepsForTtlThenReadsAgain() {
        var cache = new EvictableTtlCache<Long, String>(5_000, 100, now::get);
        assertEquals("a", cache.get(1L, k -> load("a")));
        assertEquals("a", cache.get(1L, k -> load("b")));
        assertEquals(1, reads.get());
        now.addAndGet(5_000);
        assertEquals("b", cache.get(1L, k -> load("b")));
        assertEquals(2, reads.get());
    }

    @Test
    void evictTakesEffectAtOnce() {
        var cache = new EvictableTtlCache<Long, String>(5_000, 100, now::get);
        cache.get(1L, k -> load("a"));
        cache.evict(1L);
        assertEquals("b", cache.get(1L, k -> load("b")));
    }

    @Test
    void missingValueIsNotCached() {
        var cache = new EvictableTtlCache<Long, String>(5_000, 100, now::get);
        assertNull(cache.get(1L, k -> load(null)));
        assertNull(cache.get(1L, k -> load(null)));
        assertEquals(2, reads.get());
        assertNull(cache.get(null, k -> load("x")));
    }

    @Test
    void zeroTtlNeverCaches() {
        var cache = new EvictableTtlCache<Long, String>(0, 100, now::get);
        cache.get(1L, k -> load("a"));
        cache.get(1L, k -> load("a"));
        assertEquals(2, reads.get());
    }

    @Test
    void valueReadWhileEvictedIsNotKept() {
        var cache = new EvictableTtlCache<Long, String>(5_000, 100, now::get);
        // 옛 값을 읽는 사이 바뀐 값이 커밋되고 evict 됐다
        assertEquals("old", cache.get(1L, k -> { cache.evict(1L); return load("old"); }));
        assertEquals("new", cache.get(1L, k -> load("new")));
    }

    @Test
    void overCapacityClearsAll() {
        var cache = new EvictableTtlCache<Long, String>(5_000, 2, now::get);
        cache.get(1L, k -> load("a"));
        cache.get(2L, k -> load("b"));
        cache.get(3L, k -> load("c")); // 상한에 닿아 비우고 3만 남는다
        reads.set(0);
        cache.get(1L, k -> load("a"));
        cache.get(3L, k -> load("c"));
        assertEquals(1, reads.get());
    }

    /** 다른 스레드의 evict 가 끝난 뒤의 읽기는 늘 새 값을 본다(담기와 evict 가 엇갈려도 옛 값이 남지 않음). */
    @Test
    void concurrentEvictNeverLeavesStaleValue() throws Exception {
        var cache = new EvictableTtlCache<Long, Integer>(60_000, 100, now::get);
        AtomicInteger db = new AtomicInteger();
        for (int round = 0; round < 2_000; round++) {
            CountDownLatch start = new CountDownLatch(1);
            Thread reader = new Thread(() -> {
                try { start.await(); } catch (InterruptedException e) { return; }
                cache.get(1L, k -> Optional.of(db.get()));
            });
            reader.start();
            start.countDown();
            db.incrementAndGet();  // 값을 바꾸고
            cache.evict(1L);       // 커밋 뒤 evict
            reader.join();
            assertEquals(db.get(), cache.get(1L, k -> Optional.of(db.get())), "round " + round);
        }
    }
}
