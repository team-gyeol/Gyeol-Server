package com.example.oauth2prac.global.jwt;

import java.util.Date;

/**
 * 로그아웃한 access 토큰 목록.
 * <p>
 * JWT 는 서버에 상태가 없어서, 한 번 발급하면 만료 전까지 "서명만 맞으면" 계속 통과한다.
 * 로그아웃 즉시 막으려면 "이 토큰은 더 이상 안 된다" 는 목록이 서버 어딘가에 있어야 한다.
 * 목록은 토큰의 남은 유효 시간 동안만 보관하면 된다(그 뒤에는 어차피 만료로 거절된다).
 */
public interface TokenBlacklist {

    void revoke(String token, Date expiresAt);

    boolean isRevoked(String token);
}
