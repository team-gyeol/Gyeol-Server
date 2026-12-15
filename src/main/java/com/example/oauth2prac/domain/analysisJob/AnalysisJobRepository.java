package com.example.oauth2prac.domain.analysisJob;

import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;
import java.util.List;

public interface AnalysisJobRepository extends JpaRepository<AnalysisJob, Long> {

    /** Kafka 전송 확인. 엔티티를 읽지 않고 한 번의 UPDATE 로 끝낸다 (전송 콜백마다 호출되므로). */
    @Transactional
    @Modifying
    @Query("update AnalysisJob j set j.dispatched = true where j.id = :id")
    int markDispatched(@Param("id") Long id);

    /** 아웃박스 릴레이: 접수됐지만 전송이 확인되지 않은 채 오래된 작업 */
    @Query("select j.id from AnalysisJob j " +
            "where j.status = com.example.oauth2prac.domain.analysisJob.AnalysisJobStatus.PENDING " +
            "and j.dispatched = false and j.createdAt < :before order by j.id")
    List<Long> findUndispatchedIds(@Param("before") LocalDateTime before, Pageable pageable);

    /** 마이페이지에서 이미지를 지울 때, 그 이미지를 가리키는 작업 기록도 함께 지운다 (FK) */
    @Transactional
    @Modifying
    @Query("delete from AnalysisJob j where j.originalImage.id = :originalImageId")
    int deleteByOriginalImageId(@Param("originalImageId") Long originalImageId);
}
