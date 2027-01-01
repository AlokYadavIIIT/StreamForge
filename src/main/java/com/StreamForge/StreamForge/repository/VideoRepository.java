package com.StreamForge.StreamForge.repository;

import com.StreamForge.StreamForge.entity.Video;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.UUID;

import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import com.StreamForge.StreamForge.enums.VideoStatus;

import java.time.Instant;

import jakarta.persistence.LockModeType;
import org.springframework.data.jpa.repository.Lock;
import java.util.Optional;

import org.springframework.data.domain.Pageable;
import java.util.List;

public interface VideoRepository
        extends JpaRepository<Video, UUID> {

    @Modifying(
            flushAutomatically = true,
            clearAutomatically = true
    )
    @Query("""
        UPDATE Video v
        SET v.status = :newStatus,
            v.updatedAt = :updatedAt
        WHERE v.id = :videoId
          AND v.status = :expectedStatus
        """)

    int claimForProcessing(
            @Param("videoId") UUID videoId,
            @Param("expectedStatus") VideoStatus expectedStatus,
            @Param("newStatus") VideoStatus newStatus,
            @Param("updatedAt") Instant updatedAt
    );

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
        ORDER BY v.createdAt ASC, v.id ASC
        """)
    List<UUID> findPendingVideoIds(
            @Param("status") VideoStatus status,
            Pageable pageable
    );

}