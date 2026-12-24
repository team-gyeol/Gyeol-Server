package com.example.oauth2prac.global.jwt;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;

/**
 * refresh 토큰을 DB 에 저장하기 전에 해시로 바꾼다. DB 가 유출돼도 해시로는 재발급을 받을 수 없다.
 * <p>
 * 비밀번호와 달리 토큰은 추측할 수 없는 긴 값이라, 느린 해시(BCrypt) 대신 SHA-256 으로 충분하다.
 * 같은 입력은 항상 같은 결과라서 해시로 사용자를 바로 찾을 수도 있다.
 */
public final class TokenHasher {

    private TokenHasher() {
    }

    public static String hash(String token) {
        try {
            byte[] digest = MessageDigest.getInstance("SHA-256").digest(token.getBytes(StandardCharsets.UTF_8));
            return HexFormat.of().formatHex(digest);
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("SHA-256 을 쓸 수 없습니다.", e);
        }
    }
}
