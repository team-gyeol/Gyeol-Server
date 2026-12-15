package com.example.oauth2prac.domain.analysisJob;

/** 접수 트랜잭션 안에서 발행되고, 커밋된 뒤에야 Kafka 전송으로 이어진다. */
public record AnalysisJobCreatedEvent(Long jobId) {
}
