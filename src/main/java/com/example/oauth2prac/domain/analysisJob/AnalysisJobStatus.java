package com.example.oauth2prac.domain.analysisJob;

/**
 * 비동기 분석 작업의 상태.
 * <pre>
 * PENDING ──(워커가 꺼냄)──▶ PROCESSING ──(ML 성공)──▶ COMPLETED
 *                               │  ▲
 *                     (일시 실패)│  │(재시도)
 *                               ▼  │
 *                          (재시도 소진/복구 불가) ──▶ FAILED
 * </pre>
 */
public enum AnalysisJobStatus {
    PENDING,
    PROCESSING,
    COMPLETED,
    FAILED;

    public boolean isFinished() {
        return this == COMPLETED || this == FAILED;
    }
}
