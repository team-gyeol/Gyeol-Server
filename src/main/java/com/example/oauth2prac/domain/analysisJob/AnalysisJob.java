package com.example.oauth2prac.domain.analysisJob;

import com.example.oauth2prac.domain.originalImage.OriginalImage;
import com.example.oauth2prac.domain.segmentedImage.SegmentedImage;
import com.example.oauth2prac.domain.user.User;
import com.example.oauth2prac.global.common.BaseTimeEntity;
import jakarta.persistence.*;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;

import java.time.LocalDateTime;

/**
 * 비동기 분석 요청 한 건.
 * <p>
 * 이 테이블이 곧 <b>아웃박스(outbox)</b> 다. 접수 시 DB 에 먼저 저장하고(트랜잭션),
 * 커밋 뒤에 Kafka 로 보낸다. 전송이 확인되면 {@code dispatched=true}.
 * 앱이 그 사이에 죽어 전송이 안 됐더라도, 릴레이가 {@code PENDING && !dispatched} 인 작업을 다시 보낸다.
 * → "DB 에는 있는데 큐에는 없는" 유실 작업이 생기지 않는다.
 */
@Entity
@Table(name = "analysis_job", indexes = {
        // 아웃박스 릴레이가 "전송 안 된 오래된 PENDING" 을 찾는 쿼리용
        @Index(name = "idx_analysis_job_relay", columnList = "status, dispatched, created_at")
})
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class AnalysisJob extends BaseTimeEntity {

    private static final int MAX_REASON_LENGTH = 500;

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "user_id", nullable = false)
    private User user;

    /** 실패로 끝나면 원본을 지우므로 null 이 될 수 있다. */
    @OneToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "original_image_id")
    private OriginalImage originalImage;

    @OneToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "segmented_image_id")
    private SegmentedImage segmentedImage;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 20)
    private AnalysisJobStatus status;

    /** Kafka 전송이 확인됐는가 (아웃박스 릴레이 기준) */
    @Column(nullable = false)
    private boolean dispatched;

    /** 워커가 처리를 시도한 횟수 (재시도 포함) */
    @Column(nullable = false)
    private int attempts;

    @Column(length = MAX_REASON_LENGTH)
    private String failureReason;

    private LocalDateTime completedAt;

    /**
     * 낙관적 락. 같은 메시지가 두 번 배달돼(at-least-once) 두 워커가 동시에 완료 처리하려 하면
     * 나중에 커밋하는 쪽이 실패한다 → 결과가 두 번 저장되지 않는다.
     */
    @Version
    private Long version;

    public static AnalysisJob pending(User user, OriginalImage originalImage) {
        AnalysisJob job = new AnalysisJob();
        job.user = user;
        job.originalImage = originalImage;
        job.status = AnalysisJobStatus.PENDING;
        return job;
    }

    /**
     * 워커가 메시지를 받았다는 건 전송이 끝났다는 뜻이므로 dispatched 도 함께 true 로 둔다.
     * <p>
     * 이게 없으면 "갱신 분실(lost update)" 이 생긴다: 워커가 dispatched=false 인 상태로 작업을 읽은 뒤
     * 전송 확인 콜백이 dispatched=true 로 바꿔도, 워커가 상태를 저장하면서 모든 컬럼을 다시 쓰기 때문에
     * false 로 덮어쓴다. (markDispatched 는 벌크 UPDATE 라 @Version 도 올리지 않아 낙관적 락으로도 못 잡는다)
     */
    public void startAttempt() {
        this.status = AnalysisJobStatus.PROCESSING;
        this.dispatched = true;
        this.attempts++;
    }

    public void complete(SegmentedImage segmentedImage) {
        this.segmentedImage = segmentedImage;
        this.status = AnalysisJobStatus.COMPLETED;
        this.completedAt = LocalDateTime.now();
    }

    public void fail(String reason) {
        this.status = AnalysisJobStatus.FAILED;
        this.failureReason = reason == null || reason.length() <= MAX_REASON_LENGTH
                ? reason
                : reason.substring(0, MAX_REASON_LENGTH);
        this.completedAt = LocalDateTime.now();
        this.originalImage = null;
    }

    public boolean isFinished() {
        return status.isFinished();
    }

    public boolean isOwnedBy(Long userId) {
        return user.getId().equals(userId);
    }
}
