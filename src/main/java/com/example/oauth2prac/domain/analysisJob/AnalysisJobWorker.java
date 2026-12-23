package com.example.oauth2prac.domain.analysisJob;

import lombok.RequiredArgsConstructor;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.kafka.annotation.KafkaListener;
import org.springframework.stereotype.Component;

/**
 * Kafka 컨슈머. 메시지에는 작업 번호만 들어 있다 (이미지나 결과를 싣지 않는다).
 * 실제 데이터는 DB 에서 읽는다 - 메시지가 작고, 재전송/중복이 생겨도 DB 상태로 판단할 수 있다.
 * <p>
 * concurrency 만큼 컨슈머 스레드가 뜨고, 각자 파티션을 나눠 맡는다.
 * <p>
 * worker-enabled=false 이면 이 프로세스는 접수(API)만 하고 소비하지 않는다.
 * 쿠버네티스에서 API 파드(요청 수에 맞춰 확장)와 워커 파드(쌓인 작업량에 맞춰 확장)를 같은 이미지로 나눠 띄우기 위함.
 */
@Component
@RequiredArgsConstructor
@ConditionalOnProperty(prefix = "analysis.async", name = {"enabled", "worker-enabled"}, havingValue = "true")
public class AnalysisJobWorker {

    private final AnalysisJobProcessor processor;

    @KafkaListener(
            id = "analysis-worker",
            topics = "${analysis.async.topic}",
            concurrency = "${analysis.async.worker-concurrency}")
    public void onMessage(ConsumerRecord<String, String> record) {
        processor.process(Long.valueOf(record.value()));
    }
}
