package com.example.oauth2prac.domain.analysisJob;

import com.example.oauth2prac.global.gcs.GCSUploadService;
import com.example.oauth2prac.global.security.SecurityUtils;
import io.swagger.v3.oas.annotations.Operation;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.multipart.MultipartFile;

import java.io.IOException;
import java.net.URI;

/**
 * 비동기 분석 API.
 * <ul>
 *   <li>POST /api/images/analyses - 업로드 후 바로 202 Accepted + 작업 번호 (ML 을 기다리지 않는다)</li>
 *   <li>GET  /api/images/analyses/{jobId} - 상태/결과 조회</li>
 * </ul>
 * 기존 동기 API(POST /api/images/analyze)는 그대로 둔다 (프론트 호환, 그리고 비교 측정용).
 */
@Slf4j
@RestController
@RequestMapping("/api/images/analyses")
@RequiredArgsConstructor
@ConditionalOnProperty(prefix = "analysis.async", name = "enabled", havingValue = "true")
public class AnalysisJobController {

    private final AnalysisJobService analysisJobService;
    private final GCSUploadService gcsUploadService;

    @Operation(summary = "이미지 분석 요청 (비동기) - 202 와 작업 번호를 바로 돌려준다")
    @PostMapping(consumes = "multipart/form-data")
    public ResponseEntity<AnalysisAcceptedResponseDto> accept(@RequestPart("image") MultipartFile image) throws IOException {
        Long userId = SecurityUtils.currentUserIdOrThrow();
        analysisJobService.ensureUserExists(userId);

        String imageUrl = gcsUploadService.upload(image);
        Long jobId;
        try {
            jobId = analysisJobService.accept(userId, imageUrl, image.getOriginalFilename());
        } catch (RuntimeException e) {
            // 접수 기록을 못 남겼으면 방금 올린 원본은 아무도 참조하지 않는다 → 지운다
            gcsUploadService.deleteByUrl(imageUrl);
            throw e;
        }

        AnalysisAcceptedResponseDto body = AnalysisAcceptedResponseDto.of(jobId);
        return ResponseEntity.accepted()
                .location(URI.create(body.statusUrl()))
                .body(body);
    }

    @Operation(summary = "분석 작업 상태/결과 조회")
    @GetMapping("/{jobId}")
    public AnalysisJobResponseDto get(@PathVariable Long jobId) {
        return analysisJobService.get(jobId, SecurityUtils.currentUserIdOrThrow());
    }
}
