package com.example.oauth2prac.domain.segmentedImage;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** ML 서버가 돌려준 문자열("propeller: 4개, ...")을 부품 개수로 바꾸는 로직의 단위 테스트. */
class SegmentationResponseDTOTest {

    private SegmentationResponseDTO parse(String analysisResult) {
        SegmentationResponseDTO dto = new SegmentationResponseDTO();
        dto.setAnalysisResult(analysisResult);
        dto.parseAnalysisResult();
        return dto;
    }

    @Test
    @DisplayName("네 가지 부품 개수를 모두 읽는다")
    void parseAllParts() {
        SegmentationResponseDTO dto = parse("multicopter_body: 1개, propeller: 4개, camera: 1개, leg: 4개");

        assertThat(dto.getMulticopterBodyCount()).isEqualTo(1);
        assertThat(dto.getPropellerCount()).isEqualTo(4);
        assertThat(dto.getCameraCount()).isEqualTo(1);
        assertThat(dto.getLegCount()).isEqualTo(4);
    }

    @Test
    @DisplayName("탐지된 객체가 없으면 모두 0 이다")
    void nothingDetected() {
        SegmentationResponseDTO dto = parse("탐지된 객체가 없습니다.");

        assertThat(dto.getPropellerCount()).isZero();
        assertThat(dto.getMulticopterBodyCount()).isZero();
    }

    @Test
    @DisplayName("결과가 비어 있어도 예외 없이 0 이다")
    void emptyResult() {
        assertThat(parse(null).getLegCount()).isZero();
        assertThat(parse("").getLegCount()).isZero();
    }

    @Test
    @DisplayName("모르는 부품 이름은 무시한다")
    void ignoreUnknownPart() {
        SegmentationResponseDTO dto = parse("wing: 2개, propeller: 3개");

        assertThat(dto.getPropellerCount()).isEqualTo(3);
    }

    @Test
    @DisplayName("개수가 숫자가 아니면 예외를 던진다")
    void rejectNonNumericCount() {
        assertThatThrownBy(() -> parse("propeller: 많음"))
                .isInstanceOf(IllegalArgumentException.class);
    }
}
