package com.example.oauth2prac.domain.analysisJob;

import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.data.domain.PageRequest;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.transaction.event.TransactionalEventListener;

import java.time.LocalDateTime;
import java.util.List;
import java.util.concurrent.Executor;

/**
 * 작업 번호를 Kafka 로 보낸다 (아웃박스 패턴의 "전송" 쪽).
 * <ol>
 *   <li>접수 트랜잭션이 <b>커밋된 뒤</b> 보낸다 ({@link TransactionalEventListener} AFTER_COMMIT)</li>
 *   <li>브로커가 받았다고 확인하면 dispatched=true</li>
 *   <li>확인 못 받은 작업(브로커 장애, 앱 재시작 등)은 릴레이가 주기적으로 다시 보낸다</li>
 * </ol>
 * 그래서 같은 작업이 두 번 갈 수도 있다 → 워커가 멱등하게 처리한다({@link AnalysisJobWriter}).
 * "유실보다는 중복이 낫다, 중복은 받는 쪽이 걸러낸다" 가 기본 전략이다.
 */
@Slf4j
@Component
@ConditionalOnProperty(prefix = "analysis.async", name = "enabled", havingValue = "true")
public class AnalysisJobPublisher {

    private static final int RELAY_BATCH_SIZE = 500;

    private final KafkaTemplate<String, String> kafkaTemplate;
    private final AnalysisJobRepository analysisJobRepository;
    private final Executor executor;
    private final String topic;
    private final long relayAfterSeconds;

    public AnalysisJobPublisher(KafkaTemplate<String, String> kafkaTemplate,
                                AnalysisJobRepository analysisJobRepository,
                                @Qualifier("analysisPublisherExecutor") Executor executor,
                                @Value("${analysis.async.topic}") String topic,
                                @Value("${analysis.async.relay-after-seconds}") long relayAfterSeconds) {
        this.kafkaTemplate = kafkaTemplate;
        this.analysisJobRepository = analysisJobRepository;
        this.executor = executor;
        this.topic = topic;
        this.relayAfterSeconds = relayAfterSeconds;
    }

    @TransactionalEventListener
    public void onJobCreated(AnalysisJobCreatedEvent event) {
        publish(event.jobId());
    }

    /**
     * 요청 스레드에서 바로 보내지 않고 별도 실행기에 맡긴다.
     * 브로커가 죽어 있으면 send() 가 메타데이터를 기다리며 막히는데(max.block.ms), 그 시간만큼
     * 사용자의 202 응답이 늦어지면 안 되기 때문이다. 못 보낸 작업은 릴레이가 다시 보낸다.
     */
    public void publish(Long jobId) {
        executor.execute(() -> {
            String key = jobId.toString();
            try {
                // key = 작업 번호 → 같은 작업의 재전송은 항상 같은 파티션으로 간다(같은 컨슈머가 순서대로 처리)
                kafkaTemplate.send(topic, key, key).whenCompleteAsync((result, ex) -> {
                    if (ex == null) {
                        analysisJobRepository.markDispatched(jobId);
                    } else {
                        log.warn("분석 작업 {} Kafka 전송 실패 (릴레이가 다시 보냄): {}", jobId, ex.getMessage());
                    }
                }, executor);
            } catch (Exception e) {
                log.warn("분석 작업 {} Kafka 전송 시작 실패 (릴레이가 다시 보냄): {}", jobId, e.getMessage());
            }
        });
    }

    @Scheduled(fixedDelayString = "${analysis.async.relay-interval-ms}",
            initialDelayString = "${analysis.async.relay-interval-ms}")
    public void relayUndispatched() {
        List<Long> ids = analysisJobRepository.findUndispatchedIds(
                LocalDateTime.now().minusSeconds(relayAfterSeconds), PageRequest.of(0, RELAY_BATCH_SIZE));
        if (ids.isEmpty()) {
            return;
        }
        log.warn("전송 확인이 안 된 분석 작업 {}건을 다시 보냅니다", ids.size());
        ids.forEach(this::publish);
    }
}
