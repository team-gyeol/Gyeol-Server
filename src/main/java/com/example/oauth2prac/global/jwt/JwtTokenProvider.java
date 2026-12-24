package com.example.oauth2prac.global.jwt;

import io.jsonwebtoken.Claims;
import io.jsonwebtoken.JwtException;
import io.jsonwebtoken.Jwts;
import io.jsonwebtoken.security.Keys;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.GrantedAuthority;
import org.springframework.security.core.authority.SimpleGrantedAuthority;

import java.nio.charset.StandardCharsets;
import java.security.Key;
import java.util.Collection;
import java.util.Collections;
import java.util.Date;
import java.util.Optional;
import java.util.UUID;

/**
 * access / refresh 토큰 발급과 검증.
 * <p>
 * 두 토큰은 같은 키로 서명되므로 "서명이 맞다" 만으로는 종류를 구분할 수 없다.
 * typ 클레임으로 구분해서, refresh 토큰을 access 토큰 자리에 넣어 인증하는 것을 막는다.
 * (이 클레임이 생기기 전에 발급된 토큰은 role 클레임 유무로 구분한다: access 에만 role 이 있다.)
 */
@Component

public class JwtTokenProvider {

    private static final long ACCESS_TOKEN_VALIDITY = 1000L*60*60;
    private static final long REFRESH_TOKEN_VALIDITY = 1000L*60*60*24*14;
    private static final String TYPE = "typ";
    private static final String ACCESS = "access";
    private static final String REFRESH = "refresh";

    private final Key key;

    public JwtTokenProvider(@Value("${jwt.secret}") String secret) {
        this.key = Keys.hmacShaKeyFor(secret.getBytes(StandardCharsets.UTF_8));
    }


    public String createToken(String userId, String role) {
        return Jwts.builder()
                .setSubject(userId)
                .setId(UUID.randomUUID().toString()) // 같은 초에 발급돼도 토큰이 달라야 로그아웃 무효화가 서로 섞이지 않는다
                .claim(TYPE, ACCESS)
                .claim("role", role)
                .setIssuedAt(new Date())
                .setExpiration(new Date(System.currentTimeMillis() + ACCESS_TOKEN_VALIDITY))
                .signWith(key, io.jsonwebtoken.SignatureAlgorithm.HS256)
                .compact();
    }

    public String createRefreshToken(String userId) {
        return Jwts.builder()
                .setSubject(userId)
                .setId(UUID.randomUUID().toString())
                .claim(TYPE, REFRESH)
                .setIssuedAt(new Date())
                .setExpiration(new Date(System.currentTimeMillis() + REFRESH_TOKEN_VALIDITY))
                .signWith(key,io.jsonwebtoken.SignatureAlgorithm.HS256)
                .compact();
    }

    public boolean validateToken(String token) {
        return parse(token).isPresent();
    }

    /** 서명·만료가 유효하고, 종류가 access 인 토큰만 true. 인증 필터는 이것만 쓴다. */
    public boolean isAccessToken(String token) {
        return parse(token).filter(this::isAccess).isPresent();
    }

    /** 만료 시각. 로그아웃 시 블랙리스트 보관 기간(남은 유효 시간) 계산용. 유효하지 않으면 empty. */
    public Optional<Date> getExpiration(String token) {
        return parse(token).map(Claims::getExpiration);
    }

    private boolean isAccess(Claims claims) {
        Object type = claims.get(TYPE);
        if (type != null) return ACCESS.equals(type);
        return claims.get("role") != null; // typ 도입 전 발급분
    }

    private Optional<Claims> parse(String token) {
        try {
            return Optional.of(Jwts.parserBuilder().setSigningKey(key).build().parseClaimsJws(token).getBody());
        } catch (JwtException | IllegalArgumentException e) {
            return Optional.empty();
        }
    }

    public String getUserId(String token) {
        return Jwts.parserBuilder()
                .setSigningKey(key)
                .build()
                .parseClaimsJws(token)
                .getBody()
                .getSubject();
    }

    public String getRole(String token) {
        return Jwts.parserBuilder()
                .setSigningKey(key)
                .build()
                .parseClaimsJws(token)
                .getBody()
                .get("role").toString();
    }

    /**
     * refresh 토큰에는 role 클레임이 없으므로(createRefreshToken 참고) 역할은 호출자가 DB 에서 읽어 넘긴다.
     * 역할이 바뀐 사용자도 재발급 시점의 최신 역할을 받게 된다.
     */
    public String reissue(String refreshToken, String role) {
        if (parse(refreshToken).filter(c -> !isAccess(c)).isEmpty()) {
            throw new JwtException("Invalid refresh token");
        }

        return createToken(getUserId(refreshToken), role);
    }

    public Authentication getAuthentication(String token) {

        // 1. 토큰에서 사용자 ID (principal)를 가져옵니다.
        String userId = getUserId(token);

        // 2. 토큰에서 "role" 클레임 (authorities)을 가져옵니다.
        String role = getRole(token);

        // 3. "role" 문자열을 Spring Security가 인식하는 GrantedAuthority 객체로 변환합니다.
        //    여기서는 단일 역할을 가정하므로 Collections.singletonList를 사용합니다.
        Collection<? extends GrantedAuthority> authorities =
                Collections.singletonList(new SimpleGrantedAuthority(role));

        // 4. principal, credentials(null), authorities를 사용하여
        //    UsernamePasswordAuthenticationToken (Authentication의 구현체)을 생성합니다.
        return new UsernamePasswordAuthenticationToken(userId, null, authorities);
    }
}
