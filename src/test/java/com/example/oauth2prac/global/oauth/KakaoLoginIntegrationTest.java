package com.example.oauth2prac.global.oauth;

import com.example.oauth2prac.domain.user.User;
import com.example.oauth2prac.support.IntegrationTestSupport;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.test.web.servlet.MvcResult;

import static com.github.tomakehurst.wiremock.client.WireMock.okJson;
import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.asyncDispatch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** 카카오 로그인: 사용자를 이메일이 아니라 카카오 회원번호로 구분하는지 확인한다. */
class KakaoLoginIntegrationTest extends IntegrationTestSupport {

    @Autowired private ObjectMapper objectMapper;

    @Test
    @DisplayName("이메일이 같아도 카카오 회원번호가 다르면 남의 계정으로 로그인되지 않는다")
    void sameEmailDifferentKakaoAccount() throws Exception {
        String alice = loginAs(1001, "shared@test.com");
        String mallory = loginAs(2002, "shared@test.com");
        assertThat(mallory).isNotEqualTo(alice);
    }

    @Test
    @DisplayName("이메일이 바뀌어도 회원번호가 같으면 같은 계정으로 로그인된다")
    void changedEmailSameKakaoAccount() throws Exception {
        String before = loginAs(1001, "old@test.com");
        assertThat(loginAs(1001, "new@test.com")).isEqualTo(before);
    }

    @Test
    @DisplayName("로그인하면 DB 에는 refresh 토큰 원문이 아니라 해시만 남는다")
    void storesOnlyHash() throws Exception {
        User user = userRepository.findById(Long.valueOf(loginAs(1001, "a@test.com"))).orElseThrow();
        assertThat(user.getRefreshToken()).matches("[0-9a-f]{64}");
    }

    /** 카카오 응답을 흉내 내고 로그인한 뒤, 발급된 토큰의 사용자 ID 를 돌려준다. */
    private String loginAs(long kakaoId, String email) throws Exception {
        ML_SERVER.stubFor(com.github.tomakehurst.wiremock.client.WireMock.post("/kakao/token")
                .willReturn(okJson("{\"access_token\": \"kakao\"}")));
        ML_SERVER.stubFor(com.github.tomakehurst.wiremock.client.WireMock.get("/kakao/me").willReturn(okJson("""
                {"id": %d, "properties": {"nickname": "pilot"}, "kakao_account": {"email": "%s"}}""".formatted(kakaoId, email))));
        MvcResult started = mockMvc.perform(get("/api/oauth/kakao/callback").param("code", "c")).andReturn();
        String body = mockMvc.perform(asyncDispatch(started)).andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString();
        return jwtTokenProvider.getUserId(objectMapper.readTree(body).get("accessToken").asText());
    }
}
