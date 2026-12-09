package com.example.timetoeat.global.util;

import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.Function;
import java.util.function.LongSupplier;

/**
 * 요청마다 기본키로 읽는 작은 값(회원 상태, 세션 번호)을 짧게 기억하는 메모리 캐시.
 * 값을 바꾼 트랜잭션이 커밋된 뒤 {@link #evict} 를 부르면 다음 읽기부터 새 값을 본다.
 *
 * 읽는 도중 evict 가 끼면 읽은 값(바뀌기 전 값일 수 있음)을 담지 않는다. 담기는 키 단위로 원자적인
 * {@code compute} 안에서 evict 횟수를 확인하고, evict 는 횟수를 올린 뒤 같은 키를 지운다.
 * 그래서 "확인한 뒤 담기 전" 틈에 evict 가 와도 evict 의 삭제가 담기 뒤에 실행되어 옛 값이 남지 않는다.
 *
 * 서버가 여러 대면 다른 서버의 캐시는 evict 되지 않으므로 최대 ttl 만큼 늦게 반영된다.
 * 크기가 상한을 넘으면 전부 비운다(값이 작고 ttl 이 짧아 LRU 가 필요 없다).
 */
public final class EvictableTtlCache<K, V> {
    private record Entry<V>(V value, long at) {}

    private final long ttlMs;
    private final int maxEntries;
    private final LongSupplier clock;
    private final ConcurrentHashMap<K, Entry<V>> entries = new ConcurrentHashMap<>();
    /** evict 할 때마다 오른다. 읽기 시작 때와 값이 다르면 그 사이 evict 가 있었던 것이다. */
    private final AtomicLong evictions = new AtomicLong();

    public EvictableTtlCache(long ttlMs, int maxEntries, LongSupplier clock) {
        this.ttlMs = ttlMs;
        this.maxEntries = maxEntries;
        this.clock = clock;
    }

    /** 기억한 값이 ttl 안이면 그 값, 아니면 loader 로 읽는다. loader 가 비면 null 이고 기억하지 않는다. */
    public V get(K key, Function<K, Optional<V>> loader) {
        if (key == null) return null;
        long now = clock.getAsLong();
        Entry<V> e = entries.get(key);
        if (e != null && now - e.at() < ttlMs) return e.value();

        long seen = evictions.get();
        V value = loader.apply(key).orElse(null);
        if (value != null && ttlMs > 0 && evictions.get() == seen) {
            if (entries.size() >= maxEntries) entries.clear();
            entries.compute(key, (k, old) -> evictions.get() == seen ? new Entry<>(value, now) : old);
        }
        return value;
    }

    /** 값을 바꾼 뒤(커밋 뒤) 부른다. 다음 읽기부터 새 값을 본다. */
    public void evict(K key) {
        if (key == null) return;
        evictions.incrementAndGet();
        entries.remove(key);
    }
}
