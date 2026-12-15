package com.example.oauth2prac.global.security;

import com.example.oauth2prac.domain.user.User;
import com.example.oauth2prac.support.IntegrationTestSupport;
import io.jsonwebtoken.JwtException;
import io.jsonwebtoken.Jwts;
import io.jsonwebtoken.SignatureAlgorithm;
import io.jsonwebtoken.security.Keys;
import jakarta.servlet.http.Cookie;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.nio.charset.StandardCharsets;
import java.util.Date;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.options;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * 보안 통합 테스트 (6단계).
 * 허용 출처는 application-test.yml 의 cors.allowed-origins = https://gyeol.example
 */
class SecurityIntegrationTest extends IntegrationTestSupport {

    private static final String FRONTEND = "https://gyeol.example";
    private static final String EVIL = "https://evil.example";

    // ── 개발용 토큰 API ─────────────────────────────────────────────

    @Test
    @DisplayName("개발용 토큰 발급 API 는 로컬 외 환경에 존재하지 않는다 (아무 사용자로 로그인 불가)")
    void devTokenApiIsNotExposed() throws Exception {
        User victim = createUser("victim");

        mockMvc.perform(get("/api/token/" + victim.getId()))
                .andExpect(status().isNotFound());
    }

    // ── CORS / CSRF ─────────────────────────────────────────────────

    @Test
    @DisplayName("CORS: 우리 프론트 출처의 사전 요청(preflight)은 쿠키 포함 요청까지 허용한다")
    void corsAllowsFrontend() throws Exception {
        mockMvc.perform(options("/api/mypage")
                        .header("Origin", FRONTEND)
                        .header("Access-Control-Request-Method", "GET"))
                .andExpect(status().isOk())
                .andExpect(header().string("Access-Control-Allow-Origin", FRONTEND))
                .andExpect(header().string("Access-Control-Allow-Credentials", "true"));
    }

    @Test
    @DisplayName("CORS: 다른 사이트 출처의 사전 요청은 거절한다 (예전에는 모든 출처를 허용했다)")
    void corsRejectsOtherOrigin() throws Exception {
        mockMvc.perform(options("/api/mypage")
                        .header("Origin", EVIL)
                        .header("Access-Control-Request-Method", "GET"))
                .andExpect(status().isForbidden())
                .andExpect(header().doesNotExist("Access-Control-Allow-Origin"));
    }

    @Test
    @DisplayName("CSRF: 다른 사이트가 사용자의 쿠키를 실어 보낸 로그아웃 요청은 컨트롤러에 닿기 전에 거절된다")
    void crossSiteCookieRequestIsRejected() throws Exception {
        User user = createUser("pilot");
        String refreshToken = jwtTokenProvider.createRefreshToken(user.getId().toString());
        userRepository.save(user.updateRefreshToken(refreshToken));
        String accessToken = jwtTokenProvider.createToken(user.getId().toString(), user.getRoleKey());

        mockMvc.perform(post("/api/token/logout")
                        .cookie(new Cookie("accessToken", accessToken))
                        .header("Origin", EVIL))
                .andExpect(status().isForbidden());

        // 상태 변경이 일어나지 않았다 (refresh 토큰 그대로)
        assertThat(userRepository.findById(user.getId()).orElseThrow().getRefreshToken()).isEqualTo(refreshToken);
    }

    @Test
    @DisplayName("CSRF: 우리 프론트에서 보낸 쿠키 요청은 정상 처리된다")
    void sameSiteCookieRequestWorks() throws Exception {
        User user = createUser("pilot");
        String accessToken = jwtTokenProvider.createToken(user.getId().toString(), user.getRoleKey());

        mockMvc.perform(get("/api/mypage")
                        .cookie(new Cookie("accessToken", accessToken))
                        .header("Origin", FRONTEND))
                .andExpect(status().isOk());
    }

    // ── 토큰 종류 구분 ───────────────────────────────────────────────

    @Test
    @DisplayName("refresh 토큰으로는 API 인증이 되지 않는다 (예전에는 role 이 없어 500)")
    void refreshTokenCannotAuthenticate() throws Exception {
        User user = createUser("pilot");
        String refreshToken = jwtTokenProvider.createRefreshToken(user.getId().toString());

        mockMvc.perform(get("/api/mypage").header("Authorization", "Bearer " + refreshToken))
                .andExpect(status().isForbidden());
    }

    @Test
    @DisplayName("access 토큰으로는 재발급을 받을 수 없다")
    void accessTokenCannotReissue() {
        String accessToken = jwtTokenProvider.createToken("1", "ROLE_USER");

        assertThatThrownBy(() -> jwtTokenProvider.reissue(accessToken, "ROLE_USER"))
                .isInstanceOf(JwtException.class);
    }

    @Test
    @DisplayName("배포 전에 발급된 access 토큰(typ 클레임 없음)도 계속 인증된다 (배포 시 강제 로그아웃 없음)")
    void legacyAccessTokenStillWorks() throws Exception {
        User user = createUser("pilot");
        String legacy = Jwts.builder()
                .setSubject(user.getId().toString())
                .claim("role", user.getRoleKey())
                .setIssuedAt(new Date())
                .setExpiration(new Date(System.currentTimeMillis() + 60_000))
                .signWith(Keys.hmacShaKeyFor(
                        "test-secret-key-that-is-long-enough-for-testing-12345".getBytes(StandardCharsets.UTF_8)),
                        SignatureAlgorithm.HS256)
                .compact();

        mockMvc.perform(get("/api/mypage").header("Authorization", "Bearer " + legacy))
                .andExpect(status().isOk());
    }

    // ── 로그아웃 즉시 무효화 ─────────────────────────────────────────

    @Test
    @DisplayName("로그아웃하면 쓰던 access 토큰이 만료 전이라도 즉시 거절된다 (Redis 블랙리스트)")
    void logoutRevokesAccessTokenImmediately() throws Exception {
        User user = createUser("pilot");
        String token = "Bearer " + jwtTokenProvider.createToken(user.getId().toString(), user.getRoleKey());

        mockMvc.perform(get("/api/mypage").header("Authorization", token)).andExpect(status().isOk());

        mockMvc.perform(post("/api/token/logout").header("Authorization", token)).andExpect(status().isOk());

        mockMvc.perform(get("/api/mypage").header("Authorization", token)).andExpect(status().isForbidden());
        // 다시 로그인해서 받은 새 토큰은 정상
        mockMvc.perform(get("/api/mypage").header("Authorization", bearer(user))).andExpect(status().isOk());
    }
}
