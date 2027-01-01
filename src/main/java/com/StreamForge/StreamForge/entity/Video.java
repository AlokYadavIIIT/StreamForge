package com.StreamForge.StreamForge.entity;

import com.StreamForge.StreamForge.enums.VideoStatus;

import java.time.Instant;
import java.util.UUID;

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

        this.hlsPlaylistKey = playlistKey;
        this.status = VideoStatus.READY;
    }

    public void markFailed() {

        if (this.status != VideoStatus.PROCESSING) {

            throw new IllegalStateException(
                    "Only processing videos can be marked failed"
            );
        }

        this.status = VideoStatus.FAILED;
    }


}