package com.example.timetoeat.domain.recommendation.service;

import java.time.Duration;
import java.util.concurrent.*;
import java.util.function.Supplier;

/**
 * 같은 key 의 동시 호출을 한 번으로 합친다. 먼저 온 호출이 일을 하고, 그동안 온 호출은 그 결과(또는 예외)를 같이 받는다.
 * 끝나면 key 를 지워 다음 호출은 새로 한다. 프로세스 안 잠금이라 서버가 여러 대면 대마다 한 번씩 된다.
 */
public final class SingleFlight<K, V> {

    /** shared = 다른 호출의 결과를 받았다. */
    public record Outcome<V>(V value, boolean shared) {
    }

    /** 앞 호출을 기다리다 시간이 다 됐다. */
    public static final class WaitTimeoutException extends RuntimeException {
        WaitTimeoutException() {
            super("single-flight wait timed out");
        }
    }

    private final ConcurrentHashMap<K, CompletableFuture<V>> calls = new ConcurrentHashMap<>();
    private final Duration waitLimit;

    public SingleFlight(Duration waitLimit) {
        this.waitLimit = waitLimit;
    }

    public Outcome<V> run(K key, Supplier<V> work) {
        CompletableFuture<V> mine = new CompletableFuture<>();
        CompletableFuture<V> running = calls.putIfAbsent(key, mine);
        if (running != null) return new Outcome<>(await(running), true);
        try {
            V v = work.get();
            mine.complete(v);
            return new Outcome<>(v, false);
        } catch (RuntimeException | Error e) {
            mine.completeExceptionally(e);
            throw e;
        } finally {
            calls.remove(key, mine);
        }
    }

    int inFlight() {
        return calls.size();
    }

    private V await(CompletableFuture<V> f) {
        try {
            return f.get(waitLimit.toMillis(), TimeUnit.MILLISECONDS);
        } catch (ExecutionException e) {
            Throwable c = e.getCause();
            if (c instanceof RuntimeException r) throw r;
            if (c instanceof Error err) throw err;
            throw new IllegalStateException(c);
        } catch (TimeoutException e) {
            throw new WaitTimeoutException();
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new WaitTimeoutException();
        }
    }
}
