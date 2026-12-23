package com.example.oauth2prac.domain.analysisJob;

import com.example.oauth2prac.domain.user.User;
import com.example.oauth2prac.support.IntegrationTestSupport;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.github.tomakehurst.wiremock.stubbing.Scenario;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.mock.web.MockMultipartFile;

import java.time.Duration;

import static com.github.tomakehurst.wiremock.client.WireMock.*;
import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.multipart;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

/**
 * 비동기 분석 통합 테스트: 진짜 MySQL + 진짜 Kafka 위에서
 * 접수(202) → Kafka → 워커 → ML(WireMock) → 저장 → 상태 조회 전체 흐름을 검증한다.
 * <p>
 * 워커는 다른 스레드에서 돌기 때문에 "결과가 나올 때까지 기다렸다가" 검증한다(Awaitility).
 * Thread.sleep 으로 고정 시간을 기다리면 느린 PC 에서는 실패하고 빠른 PC 에서는 시간을 낭비한다.
 */
class AsyncAnalysisIntegrationTest extends IntegrationTestSupport {

    private static final String ORIGINAL_URL =
            "https://storage.googleapis.com/gyeol-bucket/originalImage/uuid-drone.jpg";
    private static final String OK_BODY = """
            {"analysisResult": "multicopter_body: 1개, propeller: 4개, camera: 1개, leg: 4개",
             "segmentedImageUrl": "https://storage.googleapis.com/gyeol-bucket/segmented/result.jpg"}
            """;
    private static final Duration WAIT = Duration.ofSeconds(20);

    @Autowired private ObjectMapper objectMapper;
    @Autowired private KafkaTemplate<String, String> kafkaTemplate;
    @Autowired private AnalysisJobService analysisJobService;

    private User user;

    @BeforeEach
    void setUp() throws Exception {
        user = createUser("pilot");
        when(gcsUploadService.upload(any())).thenReturn(ORIGINAL_URL);
    }

    private Long accept(User who) throws Exception {
        String body = mockMvc.perform(multipart("/api/images/analyses")
                        .file(new MockMultipartFile("image", "drone.jpg", "image/jpeg", new byte[]{1, 2, 3}))
                        .header("Authorization", bearer(who)))
                .andExpect(status().isAccepted())
                .andExpect(header().string("Location", org.hamcrest.Matchers.startsWith("/api/images/analyses/")))
                .andExpect(jsonPath("$.status").value("PENDING"))
                .andReturn().getResponse().getContentAsString();
        return objectMapper.readTree(body).get("jobId").asLong();
    }

    private JsonNode jobStatus(Long jobId) throws Exception {
        String body = mockMvc.perform(get("/api/images/analyses/" + jobId).header("Authorization", bearer(user)))
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString();
        return objectMapper.readTree(body);
    }

    private AnalysisJob awaitFinished(Long jobId) {
        await().atMost(WAIT).until(() -> analysisJobRepository.findById(jobId).orElseThrow().isFinished());
        return analysisJobRepository.findById(jobId).orElseThrow();
    }

    /** 전송 확인(dispatched)은 브로커 응답 콜백에서 따로 기록되므로, 작업 완료보다 살짝 늦을 수 있다 */
    private void awaitDispatched(Long jobId) {
        await().atMost(WAIT).until(() -> analysisJobRepository.findById(jobId).orElseThrow().isDispatched());
    }

    @Test
    @DisplayName("접수하면 202 를 바로 받고, 워커가 처리한 뒤 상태 조회로 결과를 받는다")
    void acceptThenComplete() throws Exception {
        ML_SERVER.stubFor(post("/analyze-url").willReturn(okJson(OK_BODY)));

        Long jobId = accept(user);
        AnalysisJob job = awaitFinished(jobId);

        assertThat(job.getStatus()).isEqualTo(AnalysisJobStatus.COMPLETED);
        assertThat(job.getAttempts()).isEqualTo(1);
        awaitDispatched(jobId);

        JsonNode res = jobStatus(jobId);
        assertThat(res.get("status").asText()).isEqualTo("COMPLETED");
        assertThat(res.at("/result/propellerCount").asInt()).isEqualTo(4);
        assertThat(res.at("/result/legCount").asInt()).isEqualTo(4);

        ML_SERVER.verify(1, postRequestedFor(urlEqualTo("/analyze-url"))
                .withRequestBody(matchingJsonPath("$.imageUrl", equalTo(ORIGINAL_URL))));
        assertThat(segmentedImageRepository.count()).isEqualTo(1);
    }

    @Test
    @DisplayName("ML 이 잠깐 실패해도(500 두 번) 재시도로 결국 완료된다 - 사용자는 실패를 보지 않는다")
    void retriesTransientFailure() throws Exception {
        ML_SERVER.stubFor(post("/analyze-url").inScenario("flaky")
                .whenScenarioStateIs(Scenario.STARTED).willReturn(serverError()).willSetStateTo("second"));
        ML_SERVER.stubFor(post("/analyze-url").inScenario("flaky")
                .whenScenarioStateIs("second").willReturn(serverError()).willSetStateTo("healthy"));
        ML_SERVER.stubFor(post("/analyze-url").inScenario("flaky")
                .whenScenarioStateIs("healthy").willReturn(okJson(OK_BODY)));

        Long jobId = accept(user);
        AnalysisJob job = awaitFinished(jobId);

        assertThat(job.getStatus()).isEqualTo(AnalysisJobStatus.COMPLETED);
        assertThat(job.getAttempts()).isEqualTo(3);
        verify(gcsUploadService, never()).deleteByUrl(any());
    }

    @Test
    @DisplayName("ML 이 계속 실패하면 재시도를 다 쓴 뒤 FAILED 로 확정하고 원본을 정리한다")
    void failsAfterRetriesExhausted() throws Exception {
        ML_SERVER.stubFor(post("/analyze-url").willReturn(serverError()));

        Long jobId = accept(user);
        AnalysisJob job = awaitFinished(jobId);

        assertThat(job.getStatus()).isEqualTo(AnalysisJobStatus.FAILED);
        assertThat(job.getAttempts()).isGreaterThan(1);
        assertThat(jobStatus(jobId).get("failureReason").asText()).isNotBlank();
        verify(gcsUploadService).deleteByUrl(ORIGINAL_URL);
        assertThat(originalImageRepository.count()).isZero();
    }

    @Test
    @DisplayName("ML 응답 형식이 깨지면 다시 보내도 같으므로 재시도 없이 바로 FAILED")
    void invalidResponseIsNotRetried() throws Exception {
        ML_SERVER.stubFor(post("/analyze-url").willReturn(okJson("""
                {"analysisResult": "propeller: 많음", "segmentedImageUrl": "x"}
                """)));

        Long jobId = accept(user);
        AnalysisJob job = awaitFinished(jobId);

        assertThat(job.getStatus()).isEqualTo(AnalysisJobStatus.FAILED);
        assertThat(job.getAttempts()).isEqualTo(1);
        ML_SERVER.verify(1, postRequestedFor(urlEqualTo("/analyze-url")));
    }

    @Test
    @DisplayName("같은 작업 메시지가 한 번 더 와도(at-least-once) 결과는 한 번만 저장된다 (멱등)")
    void duplicateMessageIsIgnored() throws Exception {
        ML_SERVER.stubFor(post("/analyze-url").willReturn(okJson(OK_BODY)));
        Long jobId = accept(user);
        awaitFinished(jobId);

        kafkaTemplate.send("image-analysis-requests", jobId.toString(), jobId.toString()).get();

        // 2초 동안 계속 "결과 1건" 이어야 한다 (중복 처리됐다면 그 사이 2건이 되거나 ML 이 다시 호출된다)
        await().during(Duration.ofSeconds(2)).atMost(Duration.ofSeconds(3))
                .until(() -> segmentedImageRepository.count() == 1);
        ML_SERVER.verify(1, postRequestedFor(urlEqualTo("/analyze-url")));
    }

    @Test
    @DisplayName("접수는 됐는데 Kafka 로 못 보낸 작업은 아웃박스 릴레이가 다시 보내 처리된다")
    void relayPublishesUndispatchedJob() throws Exception {
        ML_SERVER.stubFor(post("/analyze-url").willReturn(okJson(OK_BODY)));
        // 이벤트(커밋 후 전송) 없이 DB 에만 PENDING 작업을 만든다 = "커밋 직후 앱이 죽어 전송 못 함" 상황
        var original = originalImageRepository.save(com.example.oauth2prac.domain.originalImage.OriginalImage.builder()
                .user(user).imageUrl(ORIGINAL_URL).fileName("drone.jpg").build());
        Long jobId = analysisJobRepository.save(AnalysisJob.pending(user, original)).getId();

        AnalysisJob job = awaitFinished(jobId);

        assertThat(job.getStatus()).isEqualTo(AnalysisJobStatus.COMPLETED);
        awaitDispatched(jobId);
    }

    @Test
    @DisplayName("다른 사람의 작업 번호로는 상태를 조회할 수 없다 (IDOR)")
    void cannotReadOthersJob() throws Exception {
        ML_SERVER.stubFor(post("/analyze-url").willReturn(okJson(OK_BODY)));
        Long jobId = accept(user);
        User other = createUser("other");

        mockMvc.perform(get("/api/images/analyses/" + jobId).header("Authorization", bearer(other)))
                .andExpect(status().isBadRequest());
        awaitFinished(jobId); // 다음 테스트로 처리 중인 작업이 넘어가지 않게
    }

    @Test
    @DisplayName("비동기로 만든 분석 결과도 마이페이지에서 삭제할 수 있다 (작업 기록 FK 함께 정리)")
    void deleteAsyncResultFromMyPage() throws Exception {
        ML_SERVER.stubFor(post("/analyze-url").willReturn(okJson(OK_BODY)));
        Long jobId = accept(user);
        awaitFinished(jobId);
        Long segmentedId = jobStatus(jobId).at("/result/segmentedImageId").asLong();

        mockMvc.perform(delete("/api/mypage/image/" + segmentedId).header("Authorization", bearer(user)))
                .andExpect(status().isOk());

        assertThat(analysisJobRepository.count()).isZero();
        assertThat(segmentedImageRepository.count()).isZero();
        assertThat(originalImageRepository.count()).isZero();
    }

    @Value("${spring.threads.virtual.enabled}") private boolean virtualThreadsEnabled;

    @Test
    @DisplayName("VT 가 켜져 있어도 Kafka 컨슈머는 플랫폼 스레드에서 돈다 (synchronized pinning 으로 캐리어 고갈 방지)")
    void consumersRunOnPlatformThreads() {
        assertThat(virtualThreadsEnabled).isTrue(); // 이 조건에서 확인해야 의미가 있다

        // getAllStackTraces 는 플랫폼 스레드만 돌려준다. 컨슈머 스레드가 여기 보이면 VT 가 아니다.
        await().atMost(WAIT).untilAsserted(() -> assertThat(Thread.getAllStackTraces().keySet())
                .filteredOn(t -> t.getName().startsWith("analysis-consumer-"))
                .hasSize(3)); // application-test.yml 의 worker-concurrency
    }
}
