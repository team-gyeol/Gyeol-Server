package com.example.oauth2prac.global.security;

import com.example.oauth2prac.global.jwt.JwtAuthenticationFilter;
import lombok.RequiredArgsConstructor;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.config.annotation.web.configuration.EnableWebSecurity;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.authentication.UsernamePasswordAuthenticationFilter;
import org.springframework.web.cors.CorsConfiguration;
import org.springframework.web.cors.CorsConfigurationSource;
import org.springframework.web.cors.UrlBasedCorsConfigurationSource;

import java.net.URI;
import java.time.Clock;
import java.util.Arrays;
import java.util.List;

@RequiredArgsConstructor
@Configuration
@EnableWebSecurity
public class SecurityConfig {

    private final JwtAuthenticationFilter jwtAuthenticationFilter;

    /** 쉼표로 여러 개. 기본값은 FRONTEND_URL (카카오 redirect-uri 에도 쓰이는 실제 프론트 주소). */
    @Value("${cors.allowed-origins}")
    private List<String> allowedOrigins;

    @Value("${rate-limit.enabled}")
    private boolean rateLimitEnabled;

    @Value("${rate-limit.analyze-per-minute}")
    private int analyzePerMinute;

    @Value("${rate-limit.auth-per-minute}")
    private int authPerMinute;

    @Bean
    public SecurityFilterChain filterChain(HttpSecurity http) throws Exception {
        http
                .cors(cors -> cors.configurationSource(corsConfigurationSource()))
                .csrf(csrf -> csrf.disable())
                // 인증은 요청마다 JWT 로 한다. 세션을 만들지 않아 로그인 안 한 요청이 메모리를 차지하지 못한다.
                .sessionManagement(session -> session.sessionCreationPolicy(SessionCreationPolicy.STATELESS))
                .authorizeHttpRequests(auth -> auth
                        .requestMatchers(
                                "/",
                                "/css/**",
                                "/images/**",
                                "/js/**",
                                "/swagger-ui.html",
                                "/swagger-ui/**",
                                "/v3/api-docs/**",
                                "/swagger-resources/**",
                                "/webjars/**",
                                "/api/token/**",
                                "/api/oauth/**", // OAuth2 로그인 콜백 API 경로
                                "/oauth2/**",     // OAuth2 로그인 시작 API 경로
                                "/actuator/health",
                                "/actuator/health/liveness",  // 쿠버네티스 프로브 (살아 있나: 실패하면 재시작)
                                "/actuator/health/readiness", // 쿠버네티스 프로브 (요청 받을 준비 됐나: 실패하면 트래픽 제외)
                                "/actuator/prometheus", // Prometheus 스크랩
                                "/favicon.ico"
                        ).permitAll()
                        .requestMatchers(org.springframework.http.HttpMethod.OPTIONS, "/**").permitAll()
                        .anyRequest().authenticated()
                )
                .logout(logout -> logout.logoutSuccessUrl("/"));

        http.addFilterBefore(jwtAuthenticationFilter, UsernamePasswordAuthenticationFilter.class);
        if (rateLimitEnabled) {
            // JWT 필터 다음에 둬야 사용자별로 셀 수 있다
            http.addFilterAfter(new RateLimitFilter(analyzePerMinute, authPerMinute, Clock.systemUTC()),
                    JwtAuthenticationFilter.class);
        }

        return http.build();
    }

    @Bean
    public CorsConfigurationSource corsConfigurationSource() {
        CorsConfiguration configuration = new CorsConfiguration();
        // 예전: setAllowedOriginPatterns("*") + allowCredentials(true)
        //  → 어느 사이트든 로그인한 사용자의 쿠키를 실어 요청하고 응답까지 읽을 수 있었다.
        // 지금: 우리 프론트 출처만 허용. Spring 의 CorsFilter 는 허용되지 않은 Origin 이 붙은 요청을
        //  컨트롤러에 닿기 전에 403 으로 거절하므로, 다른 사이트가 보낸 쿠키 요청(CSRF)도 여기서 막힌다.
        configuration.setAllowedOrigins(allowedOrigins.stream().map(SecurityConfig::toOrigin).distinct().toList());
        configuration.setAllowedMethods(Arrays.asList(
                "GET", "POST", "PUT", "DELETE", "PATCH", "OPTIONS", "HEAD"
        ));
        configuration.setAllowedHeaders(List.of("*"));
        configuration.setExposedHeaders(Arrays.asList(
                "Authorization",
                "Content-Type",
                "X-Total-Count"
        ));
        configuration.setAllowCredentials(true); // credentials 허용
        configuration.setMaxAge(3600L);

        UrlBasedCorsConfigurationSource source = new UrlBasedCorsConfigurationSource();
        source.registerCorsConfiguration("/**", configuration);

        return source;
    }

    /** "https://gyeol.app/" 처럼 경로가 붙은 주소를 출처 형식(scheme://host[:port])으로 바꾼다. */
    static String toOrigin(String url) {
        URI uri = URI.create(url.trim());
        return uri.getScheme() + "://" + uri.getHost() + (uri.getPort() == -1 ? "" : ":" + uri.getPort());
    }
}
