package com.example.oauth2prac.global.security;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.web.filter.OncePerRequestFilter;
import org.springframework.web.util.UrlPathHelper;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * 짧은 시간에 너무 많은 요청을 보내면 429 로 거절한다 (1분 고정 창).
 * <ul>
 *   <li>이미지 분석: 사용자별. 한 건마다 업로드와 ML 추론 비용이 든다.</li>
 *   <li>로그인·토큰 재발급: IP 별. 아직 누구인지 모르는 요청이라 IP 로 센다.</li>
 * </ul>
 * 횟수를 서버 메모리에 세므로 서버가 N 대면 실제 한도는 최대 N 배가 된다.
 * 운영은 최대 1대라 정확하다. 서버를 늘리면 Redis 로 옮겨야 한다.
 */
@Slf4j
public class RateLimitFilter extends OncePerRequestFilter {

    private static final long WINDOW_MILLIS = 60_000;
    /** %69mages 처럼 인코딩해 우회하지 못하도록 디코딩한 경로로 비교한다. */
    private static final UrlPathHelper PATHS = new UrlPathHelper();

    private final int analyzePerMinute;
    private final int authPerMinute;
    private final Clock clock;
    private volatile Window window = new Window(-1);

    public RateLimitFilter(int analyzePerMinute, int authPerMinute, Clock clock) {
        this.analyzePerMinute = analyzePerMinute;
        this.authPerMinute = authPerMinute;
        this.clock = clock;
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
            throws ServletException, IOException {
        String path = PATHS.getPathWithinApplication(request);
        String userId = SecurityUtils.getCurrentUserIdString();

        boolean allowed = true;
        if ("POST".equals(request.getMethod()) && path.startsWith("/api/images/") && userId != null) {
            allowed = tryAcquire("analyze:" + userId, analyzePerMinute);
        } else if (path.startsWith("/api/token/") || path.startsWith("/api/oauth/")) {
            allowed = tryAcquire("auth:" + request.getRemoteAddr(), authPerMinute);
        }

        if (allowed) {
            chain.doFilter(request, response);
            return;
        }
        log.warn("요청 횟수 제한: {} {} user={} ip={}", request.getMethod(), path, userId, request.getRemoteAddr());
        long retryAfterSeconds = (WINDOW_MILLIS - clock.millis() % WINDOW_MILLIS + 999) / 1000;
        response.setStatus(HttpStatus.TOO_MANY_REQUESTS.value());
        response.setHeader(HttpHeaders.RETRY_AFTER, String.valueOf(retryAfterSeconds));
        response.setContentType(MediaType.APPLICATION_JSON_VALUE);
        response.setCharacterEncoding(StandardCharsets.UTF_8.name());
        response.getWriter().write(
                "{\"status\":429,\"error\":\"Too Many Requests\",\"message\":\"요청이 너무 많습니다. 잠시 후 다시 시도해 주세요.\"}");
    }

    private boolean tryAcquire(String key, int limit) {
        return currentWindow().counts.computeIfAbsent(key, k -> new AtomicInteger()).incrementAndGet() <= limit;
    }

    /** 분이 바뀌면 지난 기록을 통째로 버린다. 그래서 메모리에는 최근 1분치만 남는다. */
    private Window currentWindow() {
        long id = clock.millis() / WINDOW_MILLIS;
        Window current = window;
        if (current.id == id) return current;
        synchronized (this) {
            if (window.id != id) window = new Window(id);
            return window;
        }
    }

    private static final class Window {
        private final long id;
        private final Map<String, AtomicInteger> counts = new ConcurrentHashMap<>();

        private Window(long id) {
            this.id = id;
        }
    }
}
