package com.example.oauth2prac.domain.segmentedImage;

import com.example.oauth2prac.domain.user.User;
import com.example.oauth2prac.support.IntegrationTestSupport;
import io.github.resilience4j.bulkhead.Bulkhead;
import io.github.resilience4j.bulkhead.BulkheadFullException;
import io.github.resilience4j.circuitbreaker.CircuitBreaker;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.test.web.servlet.request.MockMultipartHttpServletRequestBuilder;

import static com.github.tomakehurst.wiremock.client.WireMock.*;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.multipart;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * 하류 보호(서킷 브레이커 / 벌크헤드) 통합 테스트.
 * <p>
 * 서킷 브레이커 설정(application.yml): 최근 20건 중 최소 10건이 모인 뒤,
 * 실패율 50% 이상이거나 느린 호출(테스트에서는 300ms 초과) 비율 50% 이상이면 회로를 연다.
 */
class MlCircuitBreakerIntegrationTest extends IntegrationTestSupport {

    private static final String ORIGINAL_URL =
            "https://storage.googleapis.com/gyeol-bucket/originalImage/uuid-drone.jpg";
    private static final String OK_BODY = """
            {"analysisResult": "propeller: 4개",
             "segmentedImageUrl": "https://storage.googleapis.com/gyeol-bucket/segmented/result.jpg"}
            """;
    /** 회로 판단을 시작하는 최소 호출 수 (minimum-number-of-calls) */
    private static final int MIN_CALLS = 10;

    private User user;
    private CircuitBreaker mlCircuitBreaker;

    @BeforeEach
    void setUp() throws Exception {
        user = createUser("pilot");
        when(gcsUploadService.upload(any())).thenReturn(ORIGINAL_URL);
        mlCircuitBreaker = circuitBreakerRegistry.circuitBreaker("ml");
    }

    private MockMultipartHttpServletRequestBuilder analyzeRequest() {
        MockMultipartFile image = new MockMultipartFile(
                "image", "drone.jpg", "image/jpeg", new byte[]{1, 2, 3});
        return multipart("/api/images/analyze").file(image);
    }

    @Test
    @DisplayName("ML 서버가 계속 500 이면 회로가 열리고, 이후 요청은 ML·GCS 를 건드리지 않고 즉시 503 을 받는다")
    void opensOnFailuresAndRejectsBeforeUpload() throws Exception {
        ML_SERVER.stubFor(post("/analyze-url").willReturn(serverError()));

        for (int i = 0; i < MIN_CALLS; i++) {
            mockMvc.perform(analyzeRequest().header("Authorization", bearer(user)))
                    .andExpect(status().isInternalServerError());
        }
        assertThat(mlCircuitBreaker.getState()).isEqualTo(CircuitBreaker.State.OPEN);
        clearInvocations(gcsUploadService);

        mockMvc.perform(analyzeRequest().header("Authorization", bearer(user)))
                .andExpect(status().isServiceUnavailable())
                .andExpect(header().string("Retry-After", "10"));

        // 열린 회로: ML 서버로 요청이 더 나가지 않고(10건 그대로), 업로드도 하지 않는다
        ML_SERVER.verify(MIN_CALLS, postRequestedFor(urlEqualTo("/analyze-url")));
        verify(gcsUploadService, never()).upload(any());
    }

    @Test
    @DisplayName("ML 서버가 응답은 하지만 느리면(느린 호출 비율 초과) 회로가 열린다")
    void opensOnSlowCalls() throws Exception {
        ML_SERVER.stubFor(post("/analyze-url").willReturn(okJson(OK_BODY).withFixedDelay(400)));

        for (int i = 0; i < MIN_CALLS; i++) {
            // 느려도 응답 자체는 정상이므로 사용자는 결과를 받는다
            mockMvc.perform(analyzeRequest().header("Authorization", bearer(user)))
                    .andExpect(status().isOk());
        }

        assertThat(mlCircuitBreaker.getState()).isEqualTo(CircuitBreaker.State.OPEN);
        assertThat(mlCircuitBreaker.getMetrics().getNumberOfSlowSuccessfulCalls()).isEqualTo(MIN_CALLS);
    }

    @Test
    @DisplayName("회로가 열린 뒤 ML 이 회복되면, 시험 호출(half-open) 5건이 성공하고 회로가 다시 닫힌다")
    void closesAfterRecovery() throws Exception {
        mlCircuitBreaker.transitionToOpenState();
        // 실제로는 wait-duration-in-open-state(10s) 가 지나면 자동으로 넘어간다. 테스트에서는 바로 넘긴다.
        mlCircuitBreaker.transitionToHalfOpenState();
        ML_SERVER.stubFor(post("/analyze-url").willReturn(okJson(OK_BODY)));

        for (int i = 0; i < 5; i++) {
            mockMvc.perform(analyzeRequest().header("Authorization", bearer(user)))
                    .andExpect(status().isOk());
        }

        assertThat(mlCircuitBreaker.getState()).isEqualTo(CircuitBreaker.State.CLOSED);
    }

    @Test
    @DisplayName("ML 호출 전에 끝난 실패(잘못된 요청 400)는 ML 회로 판단에 들어가지 않는다")
    void badRequestDoesNotCountAsMlFailure() throws Exception {
        for (int i = 0; i < MIN_CALLS; i++) {
            // 존재하지 않는 사용자 → 400. ML 호출 전 단계에서 끝난다
            User ghost = createUser("ghost" + i);
            String token = bearer(ghost);
            userRepository.delete(ghost);
            mockMvc.perform(analyzeRequest().header("Authorization", token))
                    .andExpect(status().isBadRequest());
        }

        assertThat(mlCircuitBreaker.getMetrics().getNumberOfBufferedCalls()).isZero();
        assertThat(mlCircuitBreaker.getState()).isEqualTo(CircuitBreaker.State.CLOSED);
    }

    @Test
    @DisplayName("GCS 업로드 벌크헤드가 가득 차면 503 + Retry-After 로 응답한다 (500 이 아님)")
    void bulkheadFullReturns503() throws Exception {
        when(gcsUploadService.upload(any())).thenThrow(
                BulkheadFullException.createBulkheadFullException(Bulkhead.ofDefaults("gcs")));

        mockMvc.perform(analyzeRequest().header("Authorization", bearer(user)))
                .andExpect(status().isServiceUnavailable())
                .andExpect(header().string("Retry-After", "10"));

        ML_SERVER.verify(0, postRequestedFor(urlEqualTo("/analyze-url")));
    }
}
