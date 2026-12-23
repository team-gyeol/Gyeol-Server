package com.example.oauth2prac.global.jwt;

import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.data.redis.RedisConnectionFailureException;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.ValueOperations;

import java.util.Date;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.*;

/** Redis 장애 시 정책(fail-open) 단위 테스트. */
class RedisTokenBlacklistTest {

    private final StringRedisTemplate redis = mock(StringRedisTemplate.class);
    private final SimpleMeterRegistry meters = new SimpleMeterRegistry();
    private final RedisTokenBlacklist blacklist = new RedisTokenBlacklist(redis, meters);

    @Test
    @DisplayName("Redis 가 죽어도 요청은 통과시키고(fail-open) 오류 수를 남긴다")
    void failOpenWhenRedisIsDown() {
        when(redis.hasKey(anyString())).thenThrow(new RedisConnectionFailureException("down"));

        assertThat(blacklist.isRevoked("token")).isFalse();
        assertThat(meters.counter("auth.blacklist.errors").count()).isEqualTo(1.0);
    }

    @Test
    @DisplayName("이미 만료된 토큰은 저장하지 않는다 (TTL 0 이하)")
    @SuppressWarnings("unchecked")
    void expiredTokenIsNotStored() {
        ValueOperations<String, String> ops = mock(ValueOperations.class);
        when(redis.opsForValue()).thenReturn(ops);

        blacklist.revoke("token", new Date(System.currentTimeMillis() - 1000));

        verifyNoInteractions(ops);
    }
}
