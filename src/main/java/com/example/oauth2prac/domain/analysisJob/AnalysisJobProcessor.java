package com.example.oauth2prac.domain.analysisJob;

import com.example.oauth2prac.domain.originalImage.OriginalImage;
import com.example.oauth2prac.domain.segmentedImage.ImageProcessingService;
import com.example.oauth2prac.domain.segmentedImage.SegmentationResponseDTO;
import com.example.oauth2prac.global.gcs.GCSUploadService;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.Timer;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;

import java.time.Duration;
import java.util.Optional;

/** 워커가 메시지 하나(= 작업 번호 하나)를 처리하는 흐름. */
@Slf4j
@Component
@RequiredArgsConstructor
@ConditionalOnProperty(prefix = "analysis.async", name = "enabled", havingValue = "true")
public class AnalysisJobProcessor {

    private final AnalysisJobWriter writer;
    private final ImageProcessingService imageProcessingService;
    private final GCSUploadService gcsUploadService;
    private final MeterRegistry meterRegistry;

    /**
     * 실패하면 예외를 그대로 던진다. 재시도 여부와 간격은 Kafka 에러 핸들러가 정한다
     * ({@link com.example.oauth2prac.global.kafka.AsyncAnalysisConfig}).
     * ML 회로가 열려 있으면 CallNotPermittedException 이 나고, 백오프 후 다시 시도된다.
     */
    public void process(Long jobId) {
        Optional<OriginalImage> original = writer.startAttempt(jobId);
        if (original.isEmpty()) {
            return;
        }

        // 워커 스레드는 요청 스레드가 아니므로 여기서 기다려도(block) 사용자 응답과 무관하다
        SegmentationResponseDTO result = imageProcessingService.analyze(original.get()).block();

        writer.complete(jobId, result).ifPresent(elapsed -> recordEndToEnd(elapsed, "completed"));
    }

    /** 재시도를 다 썼거나 복구할 수 없는 실패 → FAILED 로 확정하고 원본을 정리한다 (동기 API 의 보상 처리와 같은 역할). */
    public void giveUp(Long jobId, String reason) {
        writer.fail(jobId, reason).ifPresent(failed -> {
            recordEndToEnd(failed.elapsed(), "failed");
            if (failed.originalImageUrl() != null) {
                try {
                    gcsUploadService.deleteByUrl(failed.originalImageUrl());
                } catch (Exception e) {
                    log.warn("실패한 작업 {} 의 원본 삭제 실패: {}", jobId, e.getMessage());
                }
            }
        });
    }

    /** 사용자가 요청한 순간부터 결과가 준비될 때까지 (큐 대기 + 재시도 + ML + 저장) */
    private void recordEndToEnd(Duration elapsed, String outcome) {
        Timer.builder("analysis.job.e2e")
                .description("비동기 분석: 접수 -> 완료/실패 확정까지")
                .tag("outcome", outcome)
                .register(meterRegistry)
                .record(elapsed);
    }
}
