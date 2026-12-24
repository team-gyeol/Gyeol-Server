package com.example.oauth2prac.global.security;

import com.example.oauth2prac.domain.user.User;
import com.example.oauth2prac.support.IntegrationTestSupport;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.http.MediaType;

import static org.hamcrest.Matchers.is;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

/** 밖으로 새어 나가면 안 되는 정보: 내부 오류 메시지, 서버 지표, API 문서, 필요 없는 세션. */
class ExposureIntegrationTest extends IntegrationTestSupport {

    private static final String GENERIC = "잘못된 요청입니다.";

    @Test
    @DisplayName("잘못된 요청은 500 이 아니라 4xx 이고, 내부 클래스 이름을 알려 주지 않는다")
    void badInputDoesNotLeakInternals() throws Exception {
        User user = createUser("pilot");
        mockMvc.perform(get("/api/mypage/image?imageId=abc").header("Authorization", bearer(user)))
                .andExpect(status().isBadRequest()).andExpect(jsonPath("$.message", is(GENERIC)));
        mockMvc.perform(get("/api/mypage/image").header("Authorization", bearer(user)))
                .andExpect(status().isBadRequest()).andExpect(jsonPath("$.message", is(GENERIC)));
        mockMvc.perform(put("/api/mypage").header("Authorization", bearer(user)))
                .andExpect(status().isMethodNotAllowed()).andExpect(jsonPath("$.message", is(GENERIC)));
        mockMvc.perform(post("/api/token/refresh").contentType(MediaType.APPLICATION_JSON).content("{\"refreshToken\":"))
                .andExpect(status().isBadRequest()).andExpect(jsonPath("$.message", is(GENERIC)));
    }

    @ParameterizedTest
    @ValueSource(strings = {"/actuator/prometheus", "/v3/api-docs", "/swagger-ui/index.html"})
    @DisplayName("서버 지표와 API 문서는 기본 설정에서 열리지 않는다")
    void internalsAreClosed(String path) throws Exception {
        mockMvc.perform(get(path)).andExpect(status().isNotFound());
    }

    @Test
    @DisplayName("로그인하지 않은 요청이 세션을 만들지 않는다")
    void noSession() throws Exception {
        mockMvc.perform(get("/api/mypage")).andExpect(status().isForbidden())
                .andExpect(request().sessionAttributeDoesNotExist("SPRING_SECURITY_SAVED_REQUEST"))
                .andExpect(cookie().doesNotExist("JSESSIONID"));
    }

    @Test
    @DisplayName("한 번에 가져올 수 있는 목록 크기는 100 으로 제한된다")
    void pageSizeIsCapped() throws Exception {
        mockMvc.perform(get("/api/mypage/images?size=1000000").header("Authorization", bearer(createUser("pilot"))))
                .andExpect(status().isOk()).andExpect(jsonPath("$.size", is(100)));
    }
}
