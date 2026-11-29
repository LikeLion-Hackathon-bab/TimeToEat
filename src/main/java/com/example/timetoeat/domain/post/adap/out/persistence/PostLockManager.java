package com.example.timetoeat.domain.post.adap.out.persistence;

import com.example.timetoeat.domain.post.application.port.out.PostLock;
import com.example.timetoeat.domain.post.domain.vo.post.PostId;
import lombok.RequiredArgsConstructor;
import org.redisson.api.RLock;
import org.redisson.api.RedissonClient;
import org.springframework.stereotype.Component;

import java.util.concurrent.TimeUnit;

@Component
@RequiredArgsConstructor
public class PostLockManager implements PostLock {

    private final RedissonClient redissonClient;
    private final ThreadLocal<RLock> lockHolder = new ThreadLocal<>();

    @Override
    public void lock(PostId postId) {
        RLock lock = redissonClient.getLock(getLockKey(postId));

        try {
            boolean available = lock.tryLock(4, 30, TimeUnit.SECONDS);
            if (!available) {
                // 같은 공고에 참여가 몰려 4초 안에 차례가 오지 않음. 다시 누르면 되므로 500 이 아니라 409(#243)
                throw new org.springframework.web.server.ResponseStatusException(
                        org.springframework.http.HttpStatus.CONFLICT, "참여 요청이 몰리고 있습니다. 잠시 후 다시 시도해 주세요.");
            }
            lockHolder.set(lock);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new RuntimeException("락 획득 중 인터럽트 발생", e);
        }
    }

    @Override
    public void unlock(PostId postId) {
        RLock lock = lockHolder.get();
        if (lock != null && lock.isHeldByCurrentThread()) {
            lock.unlock();
            lockHolder.remove();
        }
    }

    private String getLockKey(PostId postId) {
        return "POST_LOCK:" + postId.getId();
    }
}

