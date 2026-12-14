package com.example.oauth2prac.domain.segmentedImage;

import com.example.oauth2prac.global.security.SecurityUtils;
import com.example.oauth2prac.domain.originalImage.OriginalImage;
import com.example.oauth2prac.domain.user.User;
import com.example.oauth2prac.domain.originalImage.OriginalImageRepository;
import com.example.oauth2prac.domain.user.UserRepository;
import com.example.oauth2prac.global.gcs.GCSUploadService;
import io.github.resilience4j.bulkhead.BulkheadFullException;
import io.github.resilience4j.circuitbreaker.CallNotPermittedException;
import io.swagger.v3.oas.annotations.Operation;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.multipart.MultipartFile;
import reactor.core.Exceptions;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;
import reactor.core.scheduler.Schedulers;

import java.io.IOException;
import java.util.List;

@Slf4j
@RestController
@RequestMapping("/api/images")
@RequiredArgsConstructor
public class ImageAnalysisController {

    private static final int MAX_IMAGE_COUNT = 10;
    private static final int IMAGE_PROCESSING_CONCURRENCY = 3;
    /** 503 응답의 Retry-After(초). 서킷 브레이커가 열려 있는 시간(10s)과 맞춘다. */
    private static final String RETRY_AFTER_SECONDS = "10";

    private final GCSUploadService gcsUploadService;
    private final ImageProcessingService imageProcessingService;
    private final UserRepository userRepository;
    private final OriginalImageRepository originalImageRepository;

    @Operation(summary = "R-CNN 모델 적용 예측하기")
    @PostMapping(value = "/analyze", consumes = "multipart/form-data")
    public ResponseEntity<?> analyzeImage(
            @RequestPart(value = "image") MultipartFile image) {

        OriginalImage originalImage = null;
        try {
            // 1. 사용자 정보 조회
            Long userId = SecurityUtils.currentUserIdOrThrow();
            User user = userRepository.findById(userId)
                    .orElseThrow(() -> new IllegalArgumentException("사용자를 찾을 수 없습니다."));

            // ML 서버 회로가 열려 있으면 업로드 전에 바로 거절한다 (업로드 후 다시 지우는 헛일 방지)
            imageProcessingService.ensureMlAvailable();

            // 2. 이미지를 GCS에 업로드하고 원본 이미지 정보를 DB에 저장
            originalImage = uploadAndSaveOriginalImage(image, user);

            // 3. FastAPI에 분석 요청 보내고 결과를 받음
            SegmentationResponseDTO analysisResult = imageProcessingService
                    .requestSegmentation(originalImage)
                    .block();

            // 4. 클라이언트에 최종 결과 반환
            return ResponseEntity.ok(analysisResult);

        } catch (IllegalArgumentException e) {
            log.error("잘못된 요청: {}", e.getMessage());
            return ResponseEntity.status(HttpStatus.BAD_REQUEST)
                    .body(e.getMessage());
        } catch (Exception e) {
            cleanupOriginalImage(originalImage);
            Throwable cause = Exceptions.unwrap(e);
            if (isOverloadedOrUnavailable(cause)) {
                return serviceUnavailable(cause);
            }
            if (cause instanceof IOException) {
                log.error("이미지 업로드 중 오류 발생: {}", cause.getMessage(), cause);
                return ResponseEntity.status(HttpStatus.INTERNAL_SERVER_ERROR)
                        .body("이미지 업로드에 실패했습니다: " + cause.getMessage());
            }
            log.error("이미지 분석 중 오류 발생: {}", e.getMessage(), e);
            return ResponseEntity.status(HttpStatus.INTERNAL_SERVER_ERROR)
                    .body("이미지 분석에 실패했습니다: " + e.getMessage());
        }
    }

    @Operation(summary = "R-CNN 모델 적용 예측하기(여러장)")
    @PostMapping(value = "/analyze-multiple", consumes = "multipart/form-data")
    public ResponseEntity<?> analyzeMultipleImages(
            @RequestPart(value = "images") List<MultipartFile> images) {

        try {
            Long userId = SecurityUtils.currentUserIdOrThrow();
            User user = userRepository.findById(userId)
                    .orElseThrow(() -> new IllegalArgumentException("사용자를 찾을 수 없습니다."));

            // 이미지 개수 제한
            if (images.size() > MAX_IMAGE_COUNT) {
                return ResponseEntity.status(HttpStatus.BAD_REQUEST)
                        .body("한 번에 최대 " + MAX_IMAGE_COUNT + "개의 이미지만 처리할 수 있습니다.");
            }

            imageProcessingService.ensureMlAvailable();

            log.info("Processing {} images for user {}", images.size(), userId);

            List<SegmentationResponseDTO> results = Flux.fromIterable(images)
                    .flatMapSequential(image -> Mono.fromCallable(() -> uploadAndSaveOriginalImage(image, user))
                                    .subscribeOn(Schedulers.boundedElastic())
                                    .flatMap(originalImage -> imageProcessingService.requestSegmentation(originalImage)
                                            .doOnError(error -> cleanupOriginalImage(originalImage))),
                            IMAGE_PROCESSING_CONCURRENCY)
                    .collectList()
                    .block();

            MultipleImageAnalysisResponseDTO response = MultipleImageAnalysisResponseDTO.builder()
                    .totalCount(results.size())
                    .results(results)
                    .build();

            return ResponseEntity.ok(response);

        } catch (IllegalArgumentException e) {
            log.error("잘못된 요청: {}", e.getMessage());
            return ResponseEntity.status(HttpStatus.BAD_REQUEST)
                    .body(e.getMessage());
        } catch (Exception e) {
            Throwable cause = Exceptions.unwrap(e);
            if (isOverloadedOrUnavailable(cause)) {
                return serviceUnavailable(cause);
            }
            if (cause instanceof IOException) {
                log.error("이미지 업로드 중 오류 발생: {}", cause.getMessage(), cause);
                return ResponseEntity.status(HttpStatus.INTERNAL_SERVER_ERROR)
                        .body("이미지 업로드에 실패했습니다: " + cause.getMessage());
            }
            log.error("이미지 분석 중 오류 발생: {}", e.getMessage(), e);
            return ResponseEntity.status(HttpStatus.INTERNAL_SERVER_ERROR)
                    .body("이미지 분석에 실패했습니다: " + e.getMessage());
        }
    }

    /**
     * 하류 보호 장치가 요청을 거절한 경우.
     * <ul>
     *   <li>{@link CallNotPermittedException} - ML 서버 회로가 열려 있음 (장애 중)</li>
     *   <li>{@link BulkheadFullException} - GCS 동시 업로드 자리가 max-wait 안에 나지 않음 (과부하)</li>
     * </ul>
     * 둘 다 "우리 서버의 버그(500)" 가 아니라 "잠시 후 다시 시도하면 되는 상태" 이므로 503 + Retry-After 로 알린다.
     */
    private boolean isOverloadedOrUnavailable(Throwable cause) {
        return cause instanceof CallNotPermittedException || cause instanceof BulkheadFullException;
    }

    private ResponseEntity<String> serviceUnavailable(Throwable cause) {
        log.warn("하류 보호로 요청 거절: {}", cause.getMessage());
        return ResponseEntity.status(HttpStatus.SERVICE_UNAVAILABLE)
                .header(HttpHeaders.RETRY_AFTER, RETRY_AFTER_SECONDS)
                .body("요청이 많거나 분석 서버가 일시적으로 불안정합니다. 잠시 후 다시 시도해 주세요.");
    }

    private OriginalImage uploadAndSaveOriginalImage(MultipartFile image, User user) throws IOException {
        log.info("Uploading image to GCS: {}", image.getOriginalFilename());
        String imageUrl = gcsUploadService.upload(image);

        OriginalImage originalImage = OriginalImage.builder()
                .user(user)
                .imageUrl(imageUrl)
                .fileName(image.getOriginalFilename())
                .build();
        originalImageRepository.save(originalImage);
        log.info("Original image saved with ID: {}", originalImage.getId());

        return originalImage;
    }

    private void cleanupOriginalImage(OriginalImage originalImage) {
        if (originalImage == null) {
            return;
        }

        try {
            log.info("Cleaning up original image after failed analysis: {}", originalImage.getImageUrl());
            gcsUploadService.deleteByUrl(originalImage.getImageUrl());
            originalImageRepository.delete(originalImage);
        } catch (Exception cleanupError) {
            log.warn("원본 이미지 정리 중 오류 발생: {}", cleanupError.getMessage(), cleanupError);
        }
    }
}
