package com.example.oauth2prac.domain.analysisJob;

import com.example.oauth2prac.domain.user.User;
import com.example.oauth2prac.support.IntegrationTestSupport;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.ApplicationContext;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.test.context.TestPropertySource;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.multipart;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * 쿠버네티스의 API 전용 파드 설정(worker-enabled=false): 접수는 하되 Kafka 컨슈머는 띄우지 않는다.
 * (작업 처리 여부는 검증하지 않는다 - 같은 Kafka 를 쓰는 다른 테스트 컨텍스트의 워커가 가져갈 수 있다)
 */
@TestPropertySource(properties = "analysis.async.worker-enabled=false")
class ApiOnlyRoleIntegrationTest extends IntegrationTestSupport {

    @Autowired private ApplicationContext context;

    @Test
    @DisplayName("API 전용 역할: 분석 접수(202)는 되고, Kafka 워커는 만들어지지 않는다")
    void acceptsButDoesNotConsume() throws Exception {
        User user = createUser("pilot");
        when(gcsUploadService.upload(any())).thenReturn("https://storage.googleapis.com/gyeol-bucket/originalImage/a.jpg");

        mockMvc.perform(multipart("/api/images/analyses")
                        .file(new MockMultipartFile("image", "drone.jpg", "image/jpeg", new byte[]{1, 2, 3}))
                        .header("Authorization", bearer(user)))
                .andExpect(status().isAccepted());

        assertThat(context.getBeanNamesForType(AnalysisJobWorker.class)).isEmpty();
    }
}
