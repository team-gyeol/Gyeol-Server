package com.example.oauth2prac.global.jwt;

import com.example.oauth2prac.domain.user.User;
import com.example.oauth2prac.support.IntegrationTestSupport;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.http.MediaType;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** 토큰 재발급 / 로그아웃 통합 테스트. */
class TokenIntegrationTest extends IntegrationTestSupport {

    @Test
    @DisplayName("재발급: DB 에 저장된 refresh 토큰으로 새 access 토큰을 받는다")
    void refresh() throws Exception {
        User user = createUser("pilot");
        String refreshToken = jwtTokenProvider.createRefreshToken(user.getId().toString());
        userRepository.save(user.updateRefreshToken(TokenHasher.hash(refreshToken)));

        mockMvc.perform(post("/api/token/refresh")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"refreshToken\": \"" + refreshToken + "\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.accessToken").isNotEmpty());
    }

    @Test
    @DisplayName("재발급: DB 에 없는 refresh 토큰이면 401")
    void refreshWithUnknownToken() throws Exception {
        String notStored = jwtTokenProvider.createRefreshToken("999");

        mockMvc.perform(post("/api/token/refresh")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"refreshToken\": \"" + notStored + "\"}"))
                .andExpect(status().isUnauthorized());
    }

    @Test
    @DisplayName("위조된 access 토큰으로 호출하면 서버 오류(500)가 아니라 인증 실패로 거절한다")
    void forgedAccessTokenIsRejectedNotCrashing() throws Exception {
        JwtTokenProvider attacker = new JwtTokenProvider("another-secret-key-that-is-long-enough-12345678");
        String forged = attacker.createToken("1", "ROLE_USER");

        mockMvc.perform(get("/api/mypage").header("Authorization", "Bearer " + forged))
                .andExpect(status().isForbidden());
    }

    @Test
    @DisplayName("로그아웃: DB 의 refresh 토큰을 지워서 더는 재발급할 수 없게 한다")
    void logoutRevokesRefreshToken() throws Exception {
        User user = createUser("pilot");
        userRepository.save(user.updateRefreshToken(
                jwtTokenProvider.createRefreshToken(user.getId().toString())));

        mockMvc.perform(post("/api/token/logout").header("Authorization", bearer(user)))
                .andExpect(status().isOk());

        assertThat(userRepository.findById(user.getId()).orElseThrow().getRefreshToken()).isNull();
    }

    @Test
    @DisplayName("재발급: DB 에 저장된 값(해시)을 훔쳐도 재발급을 받을 수 없다")
    void storedHashCannotBeUsedAsToken() throws Exception {
        User user = createUser("pilot");
        String stored = TokenHasher.hash(jwtTokenProvider.createRefreshToken(user.getId().toString()));
        userRepository.save(user.updateRefreshToken(stored));

        mockMvc.perform(post("/api/token/refresh")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"refreshToken\": \"" + stored + "\"}"))
                .andExpect(status().isUnauthorized());
    }

    @Test
    @DisplayName("재발급: refreshToken 값이 없으면 401")
    void refreshWithoutToken() throws Exception {
        mockMvc.perform(post("/api/token/refresh").contentType(MediaType.APPLICATION_JSON).content("{}"))
                .andExpect(status().isUnauthorized());
    }
}
