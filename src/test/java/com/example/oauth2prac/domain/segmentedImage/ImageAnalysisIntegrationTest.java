package com.example.oauth2prac.domain.segmentedImage;

import com.example.oauth2prac.domain.user.User;
import com.example.oauth2prac.support.IntegrationTestSupport;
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
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * 이미지 분석 API 통합 테스트.
 * 진짜 스프링 + 진짜 MySQL 위에서, ML 서버(WireMock)와 GCS(Mock)만 가짜로 두고 전체 흐름을 검증한다.
 */
class ImageAnalysisIntegrationTest extends IntegrationTestSupport {

    private static final String ORIGINAL_URL =
            "https://storage.googleapis.com/gyeol-bucket/originalImage/uuid-drone.jpg";

    private User user;

    @BeforeEach
    void setUp() throws Exception {
        user = createUser("pilot");
        when(gcsUploadService.upload(any())).thenReturn(ORIGINAL_URL);
    }

    private MockMultipartHttpServletRequestBuilder analyzeRequest() {
        MockMultipartFile image = new MockMultipartFile(
                "image", "drone.jpg", "image/jpeg", new byte[]{1, 2, 3});
        return multipart("/api/images/analyze").file(image);
    }

    private void stubMlResponse(String analysisResult) {
        ML_SERVER.stubFor(post("/analyze-url").willReturn(okJson("""
                {"analysisResult": "%s",
                 "segmentedImageUrl": "https://storage.googleapis.com/gyeol-bucket/segmented/result.jpg"}
                """.formatted(analysisResult))));
    }

    @Test
    @DisplayName("분석 성공: 부품 개수를 응답하고 원본·결과가 DB 에 저장된다")
    void analyzeSuccess() throws Exception {
        stubMlResponse("multicopter_body: 1개, propeller: 4개, camera: 1개, leg: 4개");

        mockMvc.perform(analyzeRequest().header("Authorization", bearer(user)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.propellerCount").value(4))
                .andExpect(jsonPath("$.legCount").value(4));

        // ML 서버에는 이미지 바이트가 아니라 GCS URL 만 넘어가야 한다
        ML_SERVER.verify(postRequestedFor(urlEqualTo("/analyze-url"))
                .withRequestBody(matchingJsonPath("$.imageUrl", equalTo(ORIGINAL_URL))));

        assertThat(originalImageRepository.count()).isEqualTo(1);
        assertThat(segmentedImageRepository.findAll())
                .singleElement()
                .satisfies(saved -> {
                    assertThat(saved.getPropellerCount()).isEqualTo(4);
                    assertThat(saved.getUser().getId()).isEqualTo(user.getId());
                });
    }

    @Test
    @DisplayName("ML 서버 장애(500): 500 을 응답하고, 올려둔 원본을 GCS·DB 에서 지운다 (보상 처리)")
    void mlServerErrorCleansUpOriginal() throws Exception {
        ML_SERVER.stubFor(post("/analyze-url").willReturn(serverError()));

        mockMvc.perform(analyzeRequest().header("Authorization", bearer(user)))
                .andExpect(status().isInternalServerError());

        verify(gcsUploadService).deleteByUrl(ORIGINAL_URL);
        assertThat(originalImageRepository.count()).isZero();
        assertThat(segmentedImageRepository.count()).isZero();
    }

    @Test
    @DisplayName("ML 서버가 깨진 결과를 주면: 서버 오류(5xx)로 응답하고 원본을 정리한다")
    void malformedMlResultCleansUpOriginal() throws Exception {
        stubMlResponse("propeller: 많음");

        mockMvc.perform(analyzeRequest().header("Authorization", bearer(user)))
                .andExpect(status().is5xxServerError());

        verify(gcsUploadService).deleteByUrl(ORIGINAL_URL);
        assertThat(originalImageRepository.count()).isZero();
    }

    @Test
    @DisplayName("토큰 없이 호출하면 거절되고, GCS 업로드도 ML 호출도 일어나지 않는다")
    void rejectAnonymous() throws Exception {
        mockMvc.perform(analyzeRequest())
                .andExpect(status().isForbidden());

        verify(gcsUploadService, never()).upload(any());
        ML_SERVER.verify(0, postRequestedFor(urlEqualTo("/analyze-url")));
    }

    @Test
    @DisplayName("여러 장 분석: 입력 순서대로 결과를 돌려준다")
    void analyzeMultiple() throws Exception {
        stubMlResponse("propeller: 2개");

        mockMvc.perform(multipart("/api/images/analyze-multiple")
                        .file(new MockMultipartFile("images", "a.jpg", "image/jpeg", new byte[]{1}))
                        .file(new MockMultipartFile("images", "b.jpg", "image/jpeg", new byte[]{2}))
                        .header("Authorization", bearer(user)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.totalCount").value(2));

        assertThat(segmentedImageRepository.count()).isEqualTo(2);
    }

    @Test
    @DisplayName("여러 장 분석: 11장 이상이면 400 으로 거절한다")
    void rejectTooManyImages() throws Exception {
        MockMultipartHttpServletRequestBuilder request = multipart("/api/images/analyze-multiple");
        for (int i = 0; i < 11; i++) {
            request.file(new MockMultipartFile("images", i + ".jpg", "image/jpeg", new byte[]{1}));
        }

        mockMvc.perform(request.header("Authorization", bearer(user)))
                .andExpect(status().isBadRequest());

        verify(gcsUploadService, never()).upload(any());
    }
}
