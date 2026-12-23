package com.example.oauth2prac.domain.analysisJob;

import com.example.oauth2prac.domain.originalImage.OriginalImage;
import com.example.oauth2prac.domain.originalImage.OriginalImageRepository;
import com.example.oauth2prac.domain.user.User;
import com.example.oauth2prac.domain.user.UserRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** 비동기 분석의 접수와 상태 조회 (API 쪽). 실제 처리는 워커({@link AnalysisJobProcessor})가 한다. */
@Service
@RequiredArgsConstructor
public class AnalysisJobService {

    private final UserRepository userRepository;
    private final OriginalImageRepository originalImageRepository;
    private final AnalysisJobRepository analysisJobRepository;
    private final ApplicationEventPublisher eventPublisher;

    @Transactional(readOnly = true)
    public void ensureUserExists(Long userId) {
        if (!userRepository.existsById(userId)) {
            throw new IllegalArgumentException("사용자를 찾을 수 없습니다.");
        }
    }

    /**
     * 원본 이미지와 PENDING 작업을 한 트랜잭션으로 저장한다.
     * Kafka 전송은 여기서 하지 않는다 - 커밋 전에 보내면 워커가 아직 커밋 안 된 작업을 못 찾을 수 있고,
     * 반대로 전송 후 커밋이 실패하면 DB 에 없는 작업이 큐에 남는다. 커밋 후 전송은 {@link AnalysisJobPublisher}.
     */
    @Transactional
    public Long accept(Long userId, String imageUrl, String fileName) {
        User user = userRepository.findById(userId)
                .orElseThrow(() -> new IllegalArgumentException("사용자를 찾을 수 없습니다."));

        OriginalImage originalImage = originalImageRepository.save(OriginalImage.builder()
                .user(user)
                .imageUrl(imageUrl)
                .fileName(fileName)
                .build());

        AnalysisJob job = analysisJobRepository.save(AnalysisJob.pending(user, originalImage));
        eventPublisher.publishEvent(new AnalysisJobCreatedEvent(job.getId()));
        return job.getId();
    }

    @Transactional(readOnly = true)
    public AnalysisJobResponseDto get(Long jobId, Long userId) {
        AnalysisJob job = analysisJobRepository.findById(jobId)
                .orElseThrow(() -> new IllegalArgumentException("분석 작업을 찾을 수 없습니다."));
        // 작업 번호만 바꿔 남의 분석 결과를 보는 것(IDOR) 방지
        if (!job.isOwnedBy(userId)) {
            throw new IllegalArgumentException("본인이 요청한 분석만 조회할 수 있습니다.");
        }
        return AnalysisJobResponseDto.from(job);
    }
}
