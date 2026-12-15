package com.example.oauth2prac.global.jwt;

import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.MeterRegistry;
import lombok.extern.slf4j.Slf4j;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Component;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Duration;
import java.util.Date;
import java.util.HexFormat;

/**
 * Redis 블랙리스트. 키 = 토큰의 SHA-256, 값 없음, TTL = 토큰의 남은 유효 시간.
 * <ul>
 *   <li>토큰 원문을 저장하지 않는다(Redis 가 유출돼도 토큰을 재사용할 수 없게).</li>
 *   <li>TTL 이 지나면 Redis 가 알아서 지운다 → 목록이 무한히 커지지 않는다.</li>
 *   <li>요청마다 EXISTS 1회(로컬 기준 1ms 미만). 그래서 DB 가 아니라 메모리 저장소를 쓴다.</li>
 * </ul>
 * Redis 장애 시에는 "통과(fail-open)" 시킨다: 로그아웃한 토큰이 만료 전까지 잠시 살아나는 위험보다,
 * Redis 하나 때문에 모든 로그인 사용자의 요청이 막히는 쪽이 더 크다고 판단했다.
 * 대신 오류 수를 지표(auth_blacklist_errors_total)로 남겨 알 수 있게 한다.
 */
@Slf4j
@Component
@ConditionalOnProperty(prefix = "auth.logout-blacklist", name = "enabled", havingValue = "true")
public class RedisTokenBlacklist implements TokenBlacklist {

    private static final String PREFIX = "auth:revoked:";

    private final StringRedisTemplate redis;
    private final Counter errors;

    public RedisTokenBlacklist(StringRedisTemplate redis, MeterRegistry meterRegistry) {
        this.redis = redis;
        this.errors = Counter.builder("auth.blacklist.errors")
                .description("Redis 블랙리스트 조회/저장 실패 수 (실패 시 요청은 통과)")
                .register(meterRegistry);
    }

    @Override
    public void revoke(String token, Date expiresAt) {
        Duration ttl = Duration.ofMillis(expiresAt.getTime() - System.currentTimeMillis());
        if (ttl.isNegative() || ttl.isZero()) return; // 이미 만료된 토큰은 막을 필요가 없다
        try {
            redis.opsForValue().set(key(token), "", ttl);
        } catch (RuntimeException e) {
            errors.increment();
            log.warn("로그아웃 토큰 블랙리스트 저장 실패: {}", e.getMessage());
        }
    }

    @Override
    public boolean isRevoked(String token) {
        try {
            return Boolean.TRUE.equals(redis.hasKey(key(token)));
        } catch (RuntimeException e) {
            errors.increment();
            log.warn("로그아웃 토큰 블랙리스트 조회 실패, 통과시킴: {}", e.getMessage());
            return false;
        }
    }

    private static String key(String token) {
        try {
            byte[] hash = MessageDigest.getInstance("SHA-256").digest(token.getBytes(StandardCharsets.UTF_8));
            return PREFIX + HexFormat.of().formatHex(hash);
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }
}
