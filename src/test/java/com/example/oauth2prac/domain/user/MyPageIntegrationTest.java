package com.example.oauth2prac.domain.user;

import com.example.oauth2prac.domain.segmentedImage.SegmentedImage;
import com.example.oauth2prac.support.IntegrationTestSupport;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** 마이페이지 API 통합 테스트. 특히 "남의 데이터에 접근할 수 없는가" 를 본다. */
class MyPageIntegrationTest extends IntegrationTestSupport {

    private User me;
    private User other;

    @BeforeEach
    void setUp() {
        me = createUser("me");
        other = createUser("other");
    }

    @Test
    @DisplayName("이력 조회: 내 이미지만 페이지 단위로 돌려준다")
    void listOnlyMyImages() throws Exception {
        createAnalyzedImage(me, "1.jpg");
        createAnalyzedImage(me, "2.jpg");
        createAnalyzedImage(me, "3.jpg");
        createAnalyzedImage(other, "x.jpg");

        mockMvc.perform(get("/api/mypage/images")
                        .param("page", "1").param("size", "2")
                        .header("Authorization", bearer(me)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.content.length()").value(2))
                .andExpect(jsonPath("$.totalElements").value(3));
    }

    @Test
    @DisplayName("분석 개수: 내 이미지 수만 센다")
    void countMyImages() throws Exception {
        createAnalyzedImage(me, "1.jpg");
        createAnalyzedImage(other, "x.jpg");

        mockMvc.perform(get("/api/mypage/images/count").header("Authorization", bearer(me)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$").value(1));
    }

    @Test
    @DisplayName("단건 조회: 내 이미지는 볼 수 있다")
    void getMyImage() throws Exception {
        SegmentedImage mine = createAnalyzedImage(me, "1.jpg");

        mockMvc.perform(get("/api/mypage/image").param("imageId", mine.getId().toString())
                        .header("Authorization", bearer(me)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.id").value(mine.getId()));
    }

    @Test
    @DisplayName("단건 조회: 남의 이미지 ID 를 넣으면 거절한다 (IDOR 방지)")
    void cannotGetOthersImage() throws Exception {
        SegmentedImage othersImage = createAnalyzedImage(other, "x.jpg");

        mockMvc.perform(get("/api/mypage/image").param("imageId", othersImage.getId().toString())
                        .header("Authorization", bearer(me)))
                .andExpect(status().is4xxClientError());
    }

    @Test
    @DisplayName("삭제: 남의 이미지는 지울 수 없고 GCS 도 건드리지 않는다")
    void cannotDeleteOthersImage() throws Exception {
        SegmentedImage othersImage = createAnalyzedImage(other, "x.jpg");

        mockMvc.perform(delete("/api/mypage/image/{id}", othersImage.getId())
                        .header("Authorization", bearer(me)))
                .andExpect(status().isBadRequest());

        verify(gcsUploadService, never()).deleteByUrl(anyString());
        assertThat(segmentedImageRepository.count()).isEqualTo(1);
    }

    @Test
    @DisplayName("삭제: 내 이미지는 결과·원본 모두 GCS 와 DB 에서 지운다")
    void deleteMyImage() throws Exception {
        SegmentedImage mine = createAnalyzedImage(me, "1.jpg");

        mockMvc.perform(delete("/api/mypage/image/{id}", mine.getId())
                        .header("Authorization", bearer(me)))
                .andExpect(status().isOk());

        verify(gcsUploadService, times(2)).deleteByUrl(anyString());
        assertThat(segmentedImageRepository.count()).isZero();
        assertThat(originalImageRepository.count()).isZero();
    }
}
