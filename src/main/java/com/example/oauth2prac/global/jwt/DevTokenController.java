package com.example.oauth2prac.global.jwt;

import com.example.oauth2prac.domain.user.User;
import com.example.oauth2prac.domain.user.UserRepository;
import io.swagger.v3.oas.annotations.Operation;
import lombok.RequiredArgsConstructor;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * 개발·부하 테스트용 토큰 발급. 인증 없이 아무 사용자의 access 토큰을 만들어 준다.
 * <p>
 * 운영에 열려 있으면 사용자 번호만 바꿔 가며 누구로든 로그인할 수 있다(계정 탈취).
 * 그래서 auth.dev-token.enabled=true 인 환경(로컬 프로파일)에서만 빈을 만든다. 운영에는 이 API 자체가 없다.
 */
@RestController
@RequestMapping("/api/token")
@RequiredArgsConstructor
@ConditionalOnProperty(prefix = "auth.dev-token", name = "enabled", havingValue = "true")
public class DevTokenController {

    private final JwtTokenProvider jwtTokenProvider;
    private final UserRepository userRepository;

    @Operation(summary = "개발용 토큰 발급(access) - 로컬 전용")
    @GetMapping("/{userId}")
    public String generateToken(@PathVariable Long userId) {
        User user = userRepository.findById(userId).orElseThrow();
        return jwtTokenProvider.createToken(user.getId().toString(), user.getRoleKey());
    }
}
