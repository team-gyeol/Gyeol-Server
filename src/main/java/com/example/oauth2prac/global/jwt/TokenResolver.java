package com.example.oauth2prac.global.jwt;

import jakarta.servlet.http.Cookie;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.util.StringUtils;

/** 요청에서 access 토큰을 꺼낸다. 1순위 Authorization: Bearer 헤더, 2순위 accessToken 쿠키. */
public final class TokenResolver {

    public static final String COOKIE_NAME = "accessToken";

    private TokenResolver() {
    }

    public static String resolve(HttpServletRequest request) {
        String bearerToken = request.getHeader("Authorization");
        if (StringUtils.hasText(bearerToken) && bearerToken.startsWith("Bearer ")) {
            return bearerToken.substring(7);
        }
        Cookie[] cookies = request.getCookies();
        if (cookies != null) {
            for (Cookie cookie : cookies) {
                if (COOKIE_NAME.equals(cookie.getName())) {
                    return cookie.getValue();
                }
            }
        }
        return null;
    }
}
