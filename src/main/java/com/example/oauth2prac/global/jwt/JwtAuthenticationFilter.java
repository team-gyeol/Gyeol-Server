package com.example.oauth2prac.global.jwt;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;

import java.io.IOException;

@Slf4j
@Component
@RequiredArgsConstructor
public class JwtAuthenticationFilter extends OncePerRequestFilter {

    private final JwtTokenProvider jwtTokenProvider;
    private final TokenBlacklist tokenBlacklist;

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain filterChain)
            throws ServletException, IOException {

        // 1. 요청에서 토큰을 꺼냅니다. (헤더 or 쿠키)
        String token = TokenResolver.resolve(request);

        // 2. 토큰이 존재하고, 유효한지 검사합니다.
        // 서명·만료가 유효한 access 토큰이고, 로그아웃으로 무효화되지 않았을 때만 인증한다.
        if (token != null && jwtTokenProvider.isAccessToken(token) && !tokenBlacklist.isRevoked(token)) {
            log.debug("JWT 토큰이 유효합니다. 인증 정보를 SecurityContext에 저장합니다.");
            // 3. 토큰이 유효하면, 토큰에서 인증 정보(Authentication)를 가져옵니다.
            Authentication authentication = jwtTokenProvider.getAuthentication(token);
            // 4. SecurityContextHolder에 인증 정보를 저장합니다.
            SecurityContextHolder.getContext().setAuthentication(authentication);
        } else {
            log.debug("JWT 토큰이 없거나 유효하지 않습니다. URI: {}", request.getRequestURI());
        }

        // 5. 다음 필터로 요청을 전달합니다.
        filterChain.doFilter(request, response);
    }
}
