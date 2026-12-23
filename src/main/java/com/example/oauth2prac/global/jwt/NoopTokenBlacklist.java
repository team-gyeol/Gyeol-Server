package com.example.oauth2prac.global.jwt;

import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;

import java.util.Date;

/**
 * 블랙리스트를 끈 환경용(운영 Cloud Run 에는 아직 Redis 가 없다).
 * 이때 로그아웃은 refresh 토큰 삭제만 하고, access 토큰은 만료(1시간)까지 유효하다.
 */
@Component
@ConditionalOnProperty(prefix = "auth.logout-blacklist", name = "enabled", havingValue = "false", matchIfMissing = true)
public class NoopTokenBlacklist implements TokenBlacklist {

    @Override
    public void revoke(String token, Date expiresAt) {
    }

    @Override
    public boolean isRevoked(String token) {
        return false;
    }
}
