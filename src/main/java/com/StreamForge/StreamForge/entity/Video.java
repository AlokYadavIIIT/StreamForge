package com.StreamForge.StreamForge.entity;

import com.StreamForge.StreamForge.enums.VideoStatus;

import java.time.Instant;
import java.util.UUID;
import java.util.Objects;
import jakarta.persistence.*;

import org.springframework.data.domain.Persistable;

@Entity
@Table(name="videos")
public class Video implements Persistable<UUID> {


    @Transient
    private boolean isNew = true;

    @Id
    @Column(nullable = false, updatable = false)
    private UUID id;

    @Column(nullable = false, length = 200)
    private String title;

    @Column(columnDefinition = "TEXT")
    private String description;

    @Column(name = "original_filename",
            nullable = false,
            columnDefinition = "TEXT")
    private String originalFilename;

    @Column(name = "storage_key",
            nullable = false,
            unique = true,
            columnDefinition = "TEXT")
    private String storageKey;

    @Column(name = "file_size")
    private Long fileSize;

    @Column(name = "content_type", length = 100)
    private String contentType;

    private Long duration;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 20)
    private VideoStatus status;

    @Column(name = "hls_playlist_key",
            columnDefinition = "TEXT")
    private String hlsPlaylistKey;

    @Column(name = "thumbnail_key", length = 255)
    private String thumbnailKey;

    @Column(name = "created_at",
            nullable = false,
            updatable = false)
    private Instant createdAt;

    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt;

    @Column(name = "width")
    private Integer width;

    @Column(name = "height")
    private Integer height;

    @Column(name = "video_codec", length = 100)
    private String videoCodec;

    @Column(name = "processing_attempt_id")
    private UUID processingAttemptId;

    @Column(name = "lease_until")
    private Instant leaseUntil;

    @Column(name = "retry_count", nullable = false)
    private int retryCount = 0;

    @Column(name = "next_retry_at")
    private Instant nextRetryAt;

    @Column(name = "last_error", columnDefinition = "TEXT")
    private String lastError;

    public UUID getProcessingAttemptId() {
        return processingAttemptId;
    }

    public Instant getLeaseUntil() {
        return leaseUntil;
    }

    public int getRetryCount() {
        return retryCount;
    }

    public Instant getNextRetryAt() {
        return nextRetryAt;
    }

    public String getLastError() {
        return lastError;
    }

    protected Video() {
    }

    public Video(
            String title,
            String description,
            String originalFilename,
            String storageKey
    ) {
        this.id = UUID.randomUUID();
        this.title = title;
        this.description = description;
        this.originalFilename = originalFilename;
        this.storageKey = storageKey;
        this.status = VideoStatus.UPLOADING;
    }

    public String getThumbnailKey() {
        return thumbnailKey;
    }

    public Instant getCreatedAt() {
        return createdAt;
    }

    public Instant getUpdatedAt() {
        return updatedAt;
    }

    public String getTitle() {
        return title;
    }

    public void updateTitle(String title) {
        this.title = title;
    }

    public String getDescription() {
        return description;
    }

    public Long getFileSize() {
        return fileSize;
    }

    public Long getDuration() {
        return duration;
    }

    public VideoStatus getStatus() {
        return status;
    }

    public Integer getWidth() {
        return width;
    }

    public Integer getHeight() {
        return height;
    }

    public String getVideoCodec() {
        return videoCodec;
    }

    @PrePersist
    protected void onCreate() {

        Instant now = Instant.now();

        createdAt = now;
        updatedAt = now;
    }

    @PreUpdate
    protected void onUpdate() {

        updatedAt = Instant.now();
    }

    @Override
    public UUID getId() {
        return id;
    }

    @Override
    public boolean isNew() {
        return isNew;
    }

    public String getStorageKey() {
        return storageKey;
    }

    @PostPersist
    @PostLoad
    protected void markNotNew() {
        isNew = false;
    }

    public void markUploaded(long fileSize) {

        if (status != VideoStatus.UPLOADING) {
            throw new IllegalStateException(
                    "Video is not in uploading state"
            );
        }

        if (fileSize <= 0) {
            throw new IllegalArgumentException(
                    "File size must be positive"
            );
        }

        this.fileSize = fileSize;
        this.status = VideoStatus.UPLOADED;
    }

    public void updateMetadata(String title, String description) {
        this.title = title;
        this.description = description;
    }

    public void applyVideoMetadata(
            long durationMillis,
            int width,
            int height,
            String videoCodec
    ) {

        if (durationMillis <= 0
                || width <= 0
                || height <= 0
                || videoCodec == null
                || videoCodec.isBlank()
                || videoCodec.trim().length() > 100) {

            throw new IllegalArgumentException(
                    "Invalid video metadata"
            );
        }

        this.duration = durationMillis;
        this.width = width;
        this.height = height;
        this.videoCodec = videoCodec.trim();
    }

    public void markProcessing() {

        if (this.status != VideoStatus.UPLOADED) {

            throw new IllegalStateException(
                    "Only uploaded videos can start processing"
            );
        }

        this.status = VideoStatus.PROCESSING;
    }

    public void markReady(
            String playlistKey,
            long durationMillis,
            int width,
            int height,
            String videoCodec
    ) {

        markReady(
                playlistKey,
                durationMillis,
                width,
                height,
                videoCodec,
                false
        );
    }

    public void markReady(
            String playlistKey,
            long durationMillis,
            int width,
            int height,
            String videoCodec,
            boolean thumbnailAvailable
    ) {

        if (this.status != VideoStatus.PROCESSING) {

            throw new IllegalStateException(
                    "Only processing videos can become ready"
            );
        }

        String expectedKey =
                this.id + "/index.m3u8";

        if (!expectedKey.equals(playlistKey)) {

            throw new IllegalArgumentException(
                    "Invalid HLS playlist key"
            );
        }

        applyVideoMetadata(
                durationMillis,
                width,
                height,
                videoCodec
        );

        String publishedDirectory = this.id.toString();

        if (processingAttemptId != null) {

            publishedDirectory += "/" + processingAttemptId;
        }

        this.hlsPlaylistKey =
                publishedDirectory + "/index.m3u8";

        this.thumbnailKey = thumbnailAvailable
                ? publishedDirectory + "/thumbnail.jpg"
                : null;

        this.status = VideoStatus.READY;

        this.nextRetryAt = null;
        this.lastError = null;

        clearProcessingLease();
    }

    public void markFailed() {

        markPermanentlyFailed(null);
    }

    public boolean isLeaseExpired(Instant now) {

        return this.status == VideoStatus.PROCESSING
                && this.leaseUntil != null
                && !this.leaseUntil.isAfter(now);
    }

    public boolean hasValidLease(
            UUID attemptId,
            Instant now
    ) {

        return this.status == VideoStatus.PROCESSING
                && this.processingAttemptId != null
                && this.processingAttemptId.equals(attemptId)
                && this.leaseUntil != null
                && this.leaseUntil.isAfter(now);
    }

    public boolean canRetry(int maxRetries) {

        return this.retryCount < maxRetries;
    }

    public void scheduleRetry(
            int maxRetries,
            Instant retryAt,
            String error
    ) {

        if (this.status != VideoStatus.PROCESSING) {
            throw new IllegalStateException(
                    "Only processing videos can be retried"
            );
        }

        if (!canRetry(maxRetries)) {
            throw new IllegalStateException(
                    "Maximum retries exceeded"
            );
        }

        if (retryAt == null) {
            throw new IllegalArgumentException(
                    "Retry time is required"
            );
        }

        this.retryCount++;
        this.nextRetryAt = retryAt;
        this.lastError = error;

        clearLease();

        this.status = VideoStatus.UPLOADED;
    }
    private void clearLease() {

        this.processingAttemptId = null;
        this.leaseUntil = null;
    }
    public void scheduleRetry(
            Instant nextRetryAt,
            String errorMessage
    ) {

        if (this.status != VideoStatus.PROCESSING) {
            throw new IllegalStateException(
                    "Only processing videos can be retried"
            );
        }

        Objects.requireNonNull(
                nextRetryAt,
                "Next retry time is required"
        );

        this.retryCount = Math.incrementExact(this.retryCount);

        this.nextRetryAt = nextRetryAt;
        this.lastError = errorMessage;

        this.status = VideoStatus.UPLOADED;

        clearProcessingLease();
    }

    public void markPermanentlyFailed(String errorMessage) {

        if (this.status != VideoStatus.PROCESSING) {
            throw new IllegalStateException(
                    "Only processing videos can be marked failed"
            );
        }

        this.status = VideoStatus.FAILED;
        this.lastError = errorMessage;
        this.nextRetryAt = null;

        clearProcessingLease();
    }

    private void clearProcessingLease() {

        this.processingAttemptId = null;
        this.leaseUntil = null;
    }
    public String getHlsPlaylistKey() {
        return hlsPlaylistKey;
    }
}