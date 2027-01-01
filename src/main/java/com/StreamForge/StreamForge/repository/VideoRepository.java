package com.StreamForge.StreamForge.repository;

import com.StreamForge.StreamForge.entity.Video;
import com.StreamForge.StreamForge.enums.VideoStatus;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.repository.query.Param;
import org.springframework.data.domain.Pageable;

import jakarta.persistence.LockModeType;

import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface VideoRepository
        extends JpaRepository<Video, UUID> {

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("""
        SELECT v
        FROM Video v
        WHERE v.id = :videoId
        """)
    Optional<Video> findByIdForUpdate(
            @Param("videoId") UUID videoId
    );

    @Query("""
        SELECT v.id
        FROM Video v
        WHERE v.status = :status
          AND (
              v.nextRetryAt IS NULL
              OR v.nextRetryAt <= CURRENT_TIMESTAMP
          )
        ORDER BY v.createdAt ASC, v.id ASC
        """)
    List<UUID> findPendingVideoIds(
            @Param("status") VideoStatus status,
            Pageable pageable
    );

    @Modifying(
            flushAutomatically = true,
            clearAutomatically = true
    )
    @Query("""
        UPDATE Video v
        SET v.status = :newStatus,
            v.processingAttemptId = :attemptId,
            v.leaseUntil = :leaseUntil,
            v.nextRetryAt = null,
            v.updatedAt = :now
        WHERE v.id = :videoId
          AND v.status = :expectedStatus
          AND (
              v.nextRetryAt IS NULL
              OR v.nextRetryAt <= :now
          )
        """)
    int claimWithLease(
            @Param("videoId") UUID videoId,
            @Param("expectedStatus") VideoStatus expectedStatus,
            @Param("newStatus") VideoStatus newStatus,
            @Param("attemptId") UUID attemptId,
            @Param("leaseUntil") Instant leaseUntil,
            @Param("now") Instant now
    );

    @Modifying(
            flushAutomatically = true,
            clearAutomatically = true
    )
    @Query(value = """
        UPDATE videos
        SET lease_until = clock_timestamp()
            + (:leaseSeconds * INTERVAL '1 second'),
            updated_at = clock_timestamp()
        WHERE id = :videoId
          AND status = 'PROCESSING'
          AND processing_attempt_id = :attemptId
          AND lease_until > clock_timestamp()
        """, nativeQuery = true)
    int renewLease(
            @Param("videoId") UUID videoId,
            @Param("attemptId") UUID attemptId,
            @Param("leaseSeconds") long leaseSeconds
    );
}