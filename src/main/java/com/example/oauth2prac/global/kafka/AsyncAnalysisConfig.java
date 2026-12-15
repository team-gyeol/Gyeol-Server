package com.example.oauth2prac.global.kafka;

import com.example.oauth2prac.domain.analysisJob.AnalysisJobProcessor;
import com.example.oauth2prac.domain.segmentedImage.InvalidMlResponseException;
import lombok.extern.slf4j.Slf4j;
import org.apache.kafka.clients.admin.NewTopic;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.boot.autoconfigure.kafka.ConcurrentKafkaListenerContainerFactoryConfigurer;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.NestedExceptionUtils;
import org.springframework.core.task.SimpleAsyncTaskExecutor;
import org.springframework.kafka.config.ConcurrentKafkaListenerContainerFactory;
import org.springframework.kafka.config.TopicBuilder;
import org.springframework.kafka.core.ConsumerFactory;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.kafka.listener.DeadLetterPublishingRecoverer;
import org.springframework.kafka.listener.DefaultErrorHandler;
import org.springframework.scheduling.annotation.EnableScheduling;
import org.springframework.util.backoff.ExponentialBackOff;

import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * 비동기 분석 인프라: 토픽, 실패 처리(재시도 → DLT), 전송 실행기.
 * analysis.async.enabled=true 일 때만 켜진다 (운영 Cloud Run 에는 아직 Kafka 가 없다).
 */
@Slf4j
@Configuration
@EnableScheduling
@ConditionalOnProperty(prefix = "analysis.async", name = "enabled", havingValue = "true")
public class AsyncAnalysisConfig {

    @Bean
    public NewTopic analysisTopic(@Value("${analysis.async.topic}") String topic,
                                  @Value("${analysis.async.partitions}") int partitions) {
        // 로컬은 브로커 1대라 복제 1. 운영 클러스터라면 3(브로커 하나가 죽어도 메시지 유지).
        return TopicBuilder.name(topic).partitions(partitions).replicas(1).build();
    }

    /**
     * Dead Letter Topic: 끝내 처리하지 못한 메시지를 버리지 않고 따로 모아 둔다 (나중에 원인 분석/재처리).
     * 기본 설정은 원래 파티션 번호 그대로 보내므로 파티션 수를 원 토픽과 맞춘다.
     */
    @Bean
    public NewTopic analysisDeadLetterTopic(@Value("${analysis.async.topic}") String topic,
                                            @Value("${analysis.async.partitions}") int partitions) {
        return TopicBuilder.name(topic + ".DLT").partitions(partitions).replicas(1).build();
    }

    /**
     * 처리 실패 시 정책.
     * <ul>
     *   <li>일시적 실패(ML 500, 타임아웃, 회로 열림): 지수 백오프로 재시도. 1s → 2s → 4s ... 최대 30s 간격, 총 5분까지.
     *       ML 이 잠깐 죽어도 작업은 실패하지 않고 "늦게" 끝난다.</li>
     *   <li>복구 불가(ML 응답 형식 깨짐, 잘못된 메시지): 재시도 없이 바로 실패 처리.</li>
     *   <li>재시도를 다 쓰면: 작업 FAILED 확정 + 원본 정리 + DLT 로 보관.</li>
     * </ul>
     * 재시도 동안 그 파티션의 다음 메시지들은 기다린다(블로킹 재시도). ML 이 죽은 동안 큐에서 더 꺼내지 않으므로
     * 자연스럽게 "덜 보내기" 가 된다 - 서킷 브레이커와 같은 방향.
     */
    @Bean
    public DefaultErrorHandler analysisErrorHandler(
            KafkaTemplate<String, String> kafkaTemplate,
            AnalysisJobProcessor processor,
            @Value("${analysis.async.retry.initial-interval-ms:1000}") long initialInterval,
            @Value("${analysis.async.retry.multiplier:2.0}") double multiplier,
            @Value("${analysis.async.retry.max-interval-ms:30000}") long maxInterval,
            @Value("${analysis.async.retry.max-elapsed-ms:300000}") long maxElapsed) {

        DeadLetterPublishingRecoverer deadLetter = new DeadLetterPublishingRecoverer(kafkaTemplate);

        ExponentialBackOff backOff = new ExponentialBackOff(initialInterval, multiplier);
        backOff.setMaxInterval(maxInterval);
        backOff.setMaxElapsedTime(maxElapsed);

        DefaultErrorHandler handler = new DefaultErrorHandler((record, ex) -> {
            Throwable cause = NestedExceptionUtils.getMostSpecificCause(ex);
            log.error("분석 작업 {} 최종 실패: {}", record.value(), cause.getMessage());
            try {
                processor.giveUp(Long.valueOf(String.valueOf(record.value())), cause.getMessage());
            } catch (Exception e) {
                log.error("분석 작업 {} 실패 확정 중 오류: {}", record.value(), e.getMessage(), e);
            }
            deadLetter.accept(record, ex);
        }, backOff);
        handler.addNotRetryableExceptions(InvalidMlResponseException.class, NumberFormatException.class);
        return handler;
    }

    /**
     * 리스너(컨슈머) 컨테이너는 플랫폼 스레드로 돌린다.
     * <p>
     * spring.threads.virtual.enabled=true 이면 Boot 가 컨슈머 스레드까지 Virtual Thread 로 만든다.
     * 그런데 kafka-clients 는 내부에서 synchronized 로 대기하고, Java 21 의 VT 는 synchronized 안에서
     * 기다리는 동안 캐리어(OS 스레드)를 놓지 못한다(pinning). 컨슈머 32개가 캐리어를 모두 붙잡자
     * Tomcat 요청 VT 가 실행될 캐리어가 없어 health 까지 응답하지 않았다(부하 측정 중 실제 발생).
     * 컨슈머는 수가 고정(concurrency 개)이고 오래 사는 스레드라 VT 이득이 없으므로 플랫폼 스레드가 맞다.
     */
    @Bean
    public ConcurrentKafkaListenerContainerFactory<Object, Object> kafkaListenerContainerFactory(
            ConcurrentKafkaListenerContainerFactoryConfigurer configurer,
            ConsumerFactory<Object, Object> consumerFactory) {
        ConcurrentKafkaListenerContainerFactory<Object, Object> factory = new ConcurrentKafkaListenerContainerFactory<>();
        configurer.configure(factory, consumerFactory); // 에러 핸들러 등 Boot 설정은 그대로 적용
        factory.getContainerProperties().setListenerTaskExecutor(new SimpleAsyncTaskExecutor("analysis-consumer-"));
        return factory;
    }

    /**
     * Kafka 전송/전송확인 콜백용. 같은 이유로 플랫폼 스레드 고정 풀을 쓴다:
     * 브로커가 느릴 때 send() 는 메타데이터를 기다리며(최대 max.block.ms) synchronized 안에서 대기할 수 있다.
     * VT 로 두면 그 동안 캐리어를 붙잡으므로, 대기는 이 작은 풀 안에 가둔다.
     */
    @Bean(destroyMethod = "close")
    public ExecutorService analysisPublisherExecutor() {
        return Executors.newFixedThreadPool(4, Thread.ofPlatform().name("analysis-publisher-", 0).daemon().factory());
    }
}
