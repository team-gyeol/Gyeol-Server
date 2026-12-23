package com.example.oauth2prac.domain.analysisJob;

/** POST /api/images/analyses 의 202 응답. 클라이언트는 statusUrl 을 조회해 결과를 받는다. */
public record AnalysisAcceptedResponseDto(Long jobId, AnalysisJobStatus status, String statusUrl) {

    public static AnalysisAcceptedResponseDto of(Long jobId) {
        return new AnalysisAcceptedResponseDto(jobId, AnalysisJobStatus.PENDING, "/api/images/analyses/" + jobId);
    }
}
