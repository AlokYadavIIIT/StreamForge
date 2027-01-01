package com.StreamForge.StreamForge.processing;

import com.StreamForge.StreamForge.enums.VideoStatus;
import com.StreamForge.StreamForge.repository.VideoRepository;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.util.UUID;

import com.StreamForge.StreamForge.entity.Video;
import com.StreamForge.StreamForge.metadata.VideoMetadata;
import com.StreamForge.StreamForge.exception.VideoNotFoundException;

import java.util.Objects;

@Service
public class VideoProcessingStateService {

    private final VideoRepository videoRepository;

    public VideoProcessingStateService(
            VideoRepository videoRepository
    ) {
        this.videoRepository = videoRepository;
    }

    @Transactional
    public boolean claimVideo(UUID videoId) {

        int affectedRows =
                videoRepository.claimForProcessing(
                        videoId,
                        VideoStatus.UPLOADED,
                        VideoStatus.PROCESSING,
                        Instant.now()
                );

        return affectedRows == 1;
    }

    @Transactional
    public void completeVideo(
            UUID videoId,
            String playlistKey,
            VideoMetadata metadata
    ) {

        Objects.requireNonNull(
                metadata,
                "Video metadata is required"
        );

        Video video = videoRepository
                .findByIdForUpdate(videoId)
                .orElseThrow(
                        () -> new VideoNotFoundException(videoId)
                );

        video.markReady(
                playlistKey,
                metadata.durationMillis(),
                metadata.width(),
                metadata.height(),
                metadata.videoCodec()
        );
    }

    @Transactional
    public boolean failVideoIfProcessing(UUID videoId) {

        Video video = videoRepository
                .findByIdForUpdate(videoId)
                .orElse(null);

        if (video == null
                || video.getStatus() != VideoStatus.PROCESSING) {

            return false;
        }

        video.markFailed();

        return true;
    }

}
