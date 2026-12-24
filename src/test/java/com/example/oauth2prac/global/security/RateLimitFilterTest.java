package com.example.oauth2prac.global.security;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockFilterChain;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/** 요청 횟수 제한 단위 테스트. 시계를 직접 움직여 1분을 기다리지 않는다. */
class RateLimitFilterTest {

    private final MovableClock clock = new MovableClock();
    private final RateLimitFilter filter = new RateLimitFilter(2, 3, clock);

    @AfterEach
    void clear() {
        SecurityContextHolder.clearContext();
    }

    @Test
    @DisplayName("분석은 사용자별로 세고, 한도를 넘으면 429 와 다시 시도할 시간을 준다")
    void limitsAnalyzePerUser() throws Exception {
        loginAs("1");
        assertThat(send("POST", "/api/images/analyze", "1.1.1.1").getStatus()).isEqualTo(200);
        assertThat(send("POST", "/api/images/analyze-multiple", "2.2.2.2").getStatus()).isEqualTo(200);
        MockHttpServletResponse rejected = send("POST", "/api/images/analyze", "3.3.3.3");
        assertThat(rejected.getStatus()).isEqualTo(429);
        assertThat(rejected.getHeader("Retry-After")).isEqualTo("60");

        loginAs("2"); // 다른 사용자는 영향을 받지 않는다
        assertThat(send("POST", "/api/images/analyze", "1.1.1.1").getStatus()).isEqualTo(200);
    }

    @Test
    @DisplayName("로그인·재발급은 IP 별로 세고, 1분이 지나면 다시 허용한다")
    void limitsAuthPerIp() throws Exception {
        for (int i = 0; i < 3; i++) assertThat(send("POST", "/api/token/refresh", "1.1.1.1").getStatus()).isEqualTo(200);
        assertThat(send("GET", "/api/oauth/kakao/callback", "1.1.1.1").getStatus()).isEqualTo(429);
        assertThat(send("POST", "/api/token/refresh", "2.2.2.2").getStatus()).isEqualTo(200);

        clock.now = clock.now.plusSeconds(60);
        assertThat(send("POST", "/api/token/refresh", "1.1.1.1").getStatus()).isEqualTo(200);
    }

    @Test
    @DisplayName("경로를 인코딩해도 우회할 수 없고, 그 밖의 API 는 세지 않는다")
    void encodedPathAndOthers() throws Exception {
        for (int i = 0; i < 3; i++) send("POST", "/api/%74oken/refresh", "1.1.1.1");
        assertThat(send("POST", "/api/token/refresh", "1.1.1.1").getStatus()).isEqualTo(429);
        for (int i = 0; i < 10; i++) assertThat(send("GET", "/api/mypage", "1.1.1.1").getStatus()).isEqualTo(200);
    }

    private static void loginAs(String userId) {
        SecurityContextHolder.getContext().setAuthentication(new UsernamePasswordAuthenticationToken(userId, null, List.of()));
    }

    private MockHttpServletResponse send(String method, String uri, String ip) throws Exception {
        MockHttpServletRequest request = new MockHttpServletRequest(method, uri);
        request.setRemoteAddr(ip);
        MockHttpServletResponse response = new MockHttpServletResponse();
        filter.doFilter(request, response, new MockFilterChain());
        return response;
    }

    private static class MovableClock extends Clock {
        private Instant now = Instant.parse("2026-01-01T00:00:00Z");

        @Override public Instant instant() { return now; }
        @Override public ZoneId getZone() { return ZoneOffset.UTC; }
        @Override public Clock withZone(ZoneId zone) { return this; }
    }
}
