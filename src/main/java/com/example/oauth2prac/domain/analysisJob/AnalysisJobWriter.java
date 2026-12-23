package com.example.oauth2prac.domain.analysisJob;

import com.example.oauth2prac.domain.originalImage.OriginalImage;
import com.example.oauth2prac.domain.originalImage.OriginalImageRepository;
import com.example.oauth2prac.domain.segmentedImage.SegmentationResponseDTO;
import com.example.oauth2prac.domain.segmentedImage.SegmentedImage;
import com.example.oauth2prac.domain.segmentedImage.SegmentedImageWriter;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.hibernate.Hibernate;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

import java.time.Duration;
import java.util.Optional;

/**
 * 워커의 상태 전이를 각각 짧은 트랜잭션으로 처리한다.
 * <p>
 * ML 호출(수백 ms ~ 수십 초)을 트랜잭션 밖에 두는 것이 핵심이다.
 * 트랜잭션 안에서 ML 을 기다리면 그동안 DB 커넥션을 붙잡아 커넥션 풀이 먼저 바닥난다.
 * <p>
 * 모든 전이는 "이미 끝난 작업이면 아무것도 안 함" 으로 시작한다 = <b>멱등(idempotent)</b>.
 * Kafka 는 at-least-once 라 같은 메시지가 두 번 올 수 있기 때문이다.
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class AnalysisJobWriter {

    private final AnalysisJobRepository analysisJobRepository;
    private final OriginalImageRepository originalImageRepository;
    private final SegmentedImageWriter segmentedImageWriter;

    public record Failed(String originalImageUrl, Duration elapsed) {
    }

    /** @return 처리할 원본 이미지. 작업이 없거나 이미 끝났으면 empty (= 중복 배달, 건너뜀) */
    @Transactional
    public Optional<OriginalImage> startAttempt(Long jobId) {
        AnalysisJob job = analysisJobRepository.findById(jobId).orElse(null);
        if (job == null) {
            log.warn("분석 작업 {} 이 없습니다 (삭제됨?). 건너뜁니다.", jobId);
            return Optional.empty();
        }
        if (job.isFinished()) {
            log.info("분석 작업 {} 은 이미 {} 상태입니다. 중복 메시지로 보고 건너뜁니다.", jobId, job.getStatus());
            return Optional.empty();
        }
        job.startAttempt();
        // 트랜잭션 밖(ML 호출)에서 imageUrl 을 읽을 수 있게 프록시를 실제 엔티티로 풀어 둔다
        return Optional.of((OriginalImage) Hibernate.unproxy(job.getOriginalImage()));
    }

    /** @return 접수부터 완료까지 걸린 시간. 이미 끝난 작업이면 empty */
    @Transactional
    public Optional<Duration> complete(Long jobId, SegmentationResponseDTO result) {
        AnalysisJob job = analysisJobRepository.findById(jobId).orElse(null);
        if (job == null || job.isFinished()) {
            return Optional.empty();
        }
        SegmentedImage saved = segmentedImageWriter.save(job.getOriginalImage(), result);
        job.complete(saved);
        return Optional.of(Duration.between(job.getCreatedAt(), job.getCompletedAt()));
    }

    /** 재시도를 다 썼거나 복구할 수 없는 실패. 원본 DB 행을 지우고, 지워야 할 GCS 주소를 돌려준다. */
    @Transactional
    public Optional<Failed> fail(Long jobId, String reason) {
        AnalysisJob job = analysisJobRepository.findById(jobId).orElse(null);
        if (job == null || job.isFinished()) {
            return Optional.empty();
        }
        OriginalImage original = job.getOriginalImage();
        String originalUrl = original != null ? original.getImageUrl() : null;
        job.fail(reason);
        if (original != null) {
            originalImageRepository.delete(original);
        }
        return Optional.of(new Failed(originalUrl, Duration.between(job.getCreatedAt(), job.getCompletedAt())));
    }
}
