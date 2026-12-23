package com.example.oauth2prac.domain.segmentedImage;

import com.example.oauth2prac.domain.originalImage.OriginalImage;
import io.github.resilience4j.circuitbreaker.CallNotPermittedException;
import io.github.resilience4j.circuitbreaker.CircuitBreaker;
import io.github.resilience4j.circuitbreaker.CircuitBreakerRegistry;
import io.github.resilience4j.reactor.circuitbreaker.operator.CircuitBreakerOperator;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.Timer;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.web.reactive.function.client.WebClient;
import reactor.core.publisher.Mono;
import reactor.core.scheduler.Schedulers;

@Slf4j
@Service
public class ImageProcessingService {

    private final WebClient webClient;
    private final SegmentedImageWriter segmentedImageWriter;
    private final MeterRegistry meterRegistry;
    private final CircuitBreaker mlCircuitBreaker;

    public ImageProcessingService(WebClient webClient,
                                  SegmentedImageWriter segmentedImageWriter,
                                  MeterRegistry meterRegistry,
                                  CircuitBreakerRegistry circuitBreakerRegistry) {
        this.webClient = webClient;
        this.segmentedImageWriter = segmentedImageWriter;
        this.meterRegistry = meterRegistry;
        this.mlCircuitBreaker = circuitBreakerRegistry.circuitBreaker("ml");
    }

    /**
     * ML 서버 회로가 열려 있으면 즉시 거절한다.
     * <p>
     * 분석 요청은 "GCS 업로드 → ML 호출" 순서라, 이 확인 없이 진행하면 회로가 열려 있어도
     * 업로드를 끝낸 뒤에야 거절되고, 방금 올린 원본을 다시 지워야 한다(헛일 2번).
     * 업로드 전에 한 번 확인해서 그 비용을 없앤다.
     * <p>
     * 상태만 읽는다. half-open 의 시험 호출 자리를 여기서 쓰면 실제 호출이 그 자리를 못 쓰기 때문이다.
     */
    public void ensureMlAvailable() {
        CircuitBreaker.State state = mlCircuitBreaker.getState();
        if (state == CircuitBreaker.State.OPEN || state == CircuitBreaker.State.FORCED_OPEN) {
            throw CallNotPermittedException.createCallNotPermittedException(mlCircuitBreaker);
        }
    }

    public Mono<SegmentationResponseDTO> requestSegmentation(OriginalImage originalImage) {
        return analyze(originalImage)
                .flatMap(responseDto -> Mono.fromCallable(() -> segmentedImageWriter.save(originalImage, responseDto))
                        .subscribeOn(Schedulers.boundedElastic())
                        .doOnNext(saved -> log.debug(
                                "Segmentation result saved successfully for image ID: {}",
                                originalImage.getId()))
                        .thenReturn(responseDto))
                .doOnError(error -> log.warn(
                        "Segmentation failed for original image ID {}: {}",
                        originalImage.getId(),
                        error.getMessage()
                ));
    }

    /**
     * ML 호출 + 응답 해석까지만 서킷 브레이커로 감싼다 (저장은 하지 않는다).
     * DB 저장 실패는 ML 서버 탓이 아니므로 회로 판단에 넣지 않는다.
     * 비동기 워커는 이 메서드로 분석만 하고, 저장은 작업 상태 변경과 한 트랜잭션으로 묶는다.
     */
    public Mono<SegmentationResponseDTO> analyze(OriginalImage originalImage) {
        SegmentationRequestDto requestDto = new SegmentationRequestDto(originalImage.getImageUrl());
        log.debug("Sending segmentation request to FastAPI for image: {}", originalImage.getImageUrl());

        // 회로가 열려 있으면 아래 HTTP 호출은 구독조차 되지 않는다(ML 서버로 요청이 나가지 않음).
        // defer 로 감싸 타이머도 "실제로 호출이 나간 경우" 에만 시작·기록되게 한다.
        return Mono.defer(() -> {
                    Timer.Sample mlSample = Timer.start(meterRegistry);
                    return webClient.post()
                            .uri("/analyze-url")
                            .bodyValue(requestDto)
                            .retrieve()
                            // JSON -> DTO
                            .bodyToMono(SegmentationResponseDTO.class)
                            .doOnSuccess(r -> recordMl(mlSample, "success"))
                            .doOnError(e -> recordMl(mlSample, "failure"));
                })
                .map(this::parseOrThrow)
                .transformDeferred(CircuitBreakerOperator.of(mlCircuitBreaker));
    }

    private SegmentationResponseDTO parseOrThrow(SegmentationResponseDTO responseDto) {
        try {
            responseDto.parseAnalysisResult();
            return responseDto;
        } catch (IllegalArgumentException e) {
            // 응답 형식이 깨진 건 ML 서버 쪽 문제다. IllegalArgumentException 그대로 두면
            // 컨트롤러가 "잘못된 요청(400)" 으로 분류해 원본 정리(보상 처리)를 건너뛴다.
            throw new InvalidMlResponseException(
                    "ML 서버 응답 형식이 올바르지 않습니다: " + responseDto.getAnalysisResult(), e);
        }
    }

    private void recordMl(Timer.Sample sample, String outcome) {
        sample.stop(Timer.builder("ml.segmentation")
                .description("FastAPI 세그멘테이션 호출 소요시간")
                .tag("outcome", outcome)
                .register(meterRegistry));
    }
}
