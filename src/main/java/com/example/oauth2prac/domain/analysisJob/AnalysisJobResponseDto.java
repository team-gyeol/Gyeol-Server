package com.example.oauth2prac.domain.analysisJob;

import com.example.oauth2prac.domain.segmentedImage.SegmentedImage;

import java.time.LocalDateTime;

/** GET /api/images/analyses/{jobId} 응답. COMPLETED 일 때만 result, FAILED 일 때만 failureReason 이 채워진다. */
public record AnalysisJobResponseDto(
        Long jobId,
        AnalysisJobStatus status,
        LocalDateTime requestedAt,
        LocalDateTime completedAt,
        Result result,
        String failureReason
) {
    public record Result(
            Long segmentedImageId,
            String segmentedImageUrl,
            String analysisResult,
            Integer multicopterBodyCount,
            Integer propellerCount,
            Integer cameraCount,
            Integer legCount
    ) {
        static Result from(SegmentedImage s) {
            return new Result(s.getId(), s.getImageUrl(), s.getAnalysisResult(),
                    s.getMulticopterBodyCount(), s.getPropellerCount(), s.getCameraCount(), s.getLegCount());
        }
    }

    public static AnalysisJobResponseDto from(AnalysisJob job) {
        return new AnalysisJobResponseDto(
                job.getId(),
                job.getStatus(),
                job.getCreatedAt(),
                job.getCompletedAt(),
                job.getStatus() == AnalysisJobStatus.COMPLETED && job.getSegmentedImage() != null
                        ? Result.from(job.getSegmentedImage()) : null,
                job.getStatus() == AnalysisJobStatus.FAILED ? job.getFailureReason() : null
        );
    }
}
