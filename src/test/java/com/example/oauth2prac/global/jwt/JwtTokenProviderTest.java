package com.example.oauth2prac.global.jwt;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * 단위 테스트: 스프링을 띄우지 않고 JwtTokenProvider 객체 하나만 직접 만들어 시험한다.
 * DB·네트워크가 없으니 수 ms 안에 끝난다.
 */
class JwtTokenProviderTest {

    private static final String SECRET = "test-secret-key-that-is-long-enough-for-testing-12345";
    private final JwtTokenProvider provider = new JwtTokenProvider(SECRET);

    @Test
    @DisplayName("발급한 access 토큰에서 사용자 ID 와 역할을 다시 꺼낼 수 있다")
    void createAndParse() {
        String token = provider.createToken("42", "ROLE_USER");

        assertThat(provider.validateToken(token)).isTrue();
        assertThat(provider.getUserId(token)).isEqualTo("42");
        assertThat(provider.getRole(token)).isEqualTo("ROLE_USER");
    }

    @Test
    @DisplayName("다른 비밀키로 서명된 토큰은 위조로 보고 거절한다")
    void rejectTokenSignedWithOtherKey() {
        JwtTokenProvider attacker = new JwtTokenProvider("another-secret-key-that-is-long-enough-12345678");
        String forged = attacker.createToken("42", "ROLE_USER");

        assertThat(provider.validateToken(forged)).isFalse();
    }

    @Test
    @DisplayName("형식이 깨진 문자열은 예외 없이 false 를 돌려준다")
    void rejectGarbage() {
        assertThat(provider.validateToken("not.a.jwt")).isFalse();
        assertThat(provider.validateToken("")).isFalse();
    }

    @Test
    @DisplayName("refresh 토큰으로 access 토큰을 재발급할 수 있다")
    void reissueFromRefreshToken() {
        String refresh = provider.createRefreshToken("42");

        String newAccess = provider.reissue(refresh, "ROLE_USER");

        assertThat(provider.getUserId(newAccess)).isEqualTo("42");
        assertThat(provider.getRole(newAccess)).isEqualTo("ROLE_USER");
    }
}
