package com.StreamForge.StreamForge.processing;

import com.StreamForge.StreamForge.entity.Video;
import com.StreamForge.StreamForge.enums.VideoStatus;
import com.StreamForge.StreamForge.exception.VideoNotFoundException;
import com.StreamForge.StreamForge.metadata.VideoMetadata;
import com.StreamForge.StreamForge.repository.VideoRepository;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;

@Service
public class VideoProcessingStateService {

    private static final Logger log =
            LoggerFactory.getLogger(
                    VideoProcessingStateService.class
            );

    private final VideoRepository videoRepository;
    private final VideoRetryPolicy retryPolicy;
    private final VideoFailureClassifier failureClassifier;

    private final long leaseDurationSeconds;

    public VideoProcessingStateService(
            VideoRepository videoRepository,
            VideoRetryPolicy retryPolicy,
            VideoFailureClassifier failureClassifier,

            @Value("${app.processing.lease-duration-seconds}")
            long leaseDurationSeconds
    ) {

        if (leaseDurationSeconds <= 0) {
            throw new IllegalArgumentException(
                    "Lease duration must be positive"
            );
        }

        this.videoRepository = videoRepository;
        this.retryPolicy = retryPolicy;
        this.failureClassifier = failureClassifier;
        this.leaseDurationSeconds = leaseDurationSeconds;
    }

    // 1. Atomically claim a video with a processing lease

    @Transactional
    public Optional<UUID> claimVideo(UUID videoId) {

        Objects.requireNonNull(
                videoId,
                "Video ID is required"
        );

        UUID attemptId = UUID.randomUUID();

        Instant now = Instant.now();

        Instant leaseUntil =
                now.plusSeconds(leaseDurationSeconds);

        int affectedRows =
                videoRepository.claimWithLease(
                        videoId,
                        VideoStatus.UPLOADED,
                        VideoStatus.PROCESSING,
                        attemptId,
                        leaseUntil,
                        now
                );

        if (affectedRows == 1) {

            log.info(
                    "Claimed video {} with attempt {}",
                    videoId,
                    attemptId
            );

            return Optional.of(attemptId);
        }

        return Optional.empty();
    }

    // 2. Complete processing without thumbnail.
    // Preserves compatibility with existing callers.

    @Transactional
    public void completeVideo(
            UUID videoId,
            UUID attemptId,
            String playlistKey,
            VideoMetadata metadata
    ) {

        completeVideo(
                videoId,
                attemptId,
                playlistKey,
                metadata,
                false
        );
    }

    // 3. Complete processing with optional thumbnail.
    // Publish both keys in the same transaction.

    @Transactional
    public void completeVideo(
            UUID videoId,
            UUID attemptId,
            String playlistKey,
            VideoMetadata metadata,
            boolean thumbnailAvailable
    ) {

        Objects.requireNonNull(
                videoId,
                "Video ID is required"
        );

        Objects.requireNonNull(
                attemptId,
                "Attempt ID is required"
        );

        Objects.requireNonNull(
                metadata,
                "Video metadata is required"
        );

        Video video = videoRepository
                .findByIdForUpdate(videoId)
                .orElseThrow(
                        () -> new VideoNotFoundException(videoId)
                );

        if (!video.hasValidLease(attemptId, Instant.now())) {

            throw new IllegalStateException(
                    "Processing lease expired or ownership lost"
            );
        }

        video.markReady(
                playlistKey,
                metadata.durationMillis(),
                metadata.width(),
                metadata.height(),
                metadata.videoCodec(),
                thumbnailAvailable
        );

        log.info(
                "Video {} completed with attempt {}. Thumbnail available: {}",
                videoId,
                attemptId,
                thumbnailAvailable
        );
    }

    // 4. Handle processing failure and schedule retries

    @Transactional
    public boolean handleProcessingFailure(
            UUID videoId,
            UUID attemptId,
            Throwable failure
    ) {

        Objects.requireNonNull(
                videoId,
                "Video ID is required"
        );

        Objects.requireNonNull(
                attemptId,
                "Attempt ID is required"
        );

        Objects.requireNonNull(
                failure,
                "Processing failure is required"
        );

        Video video = videoRepository
                .findByIdForUpdate(videoId)
                .orElse(null);

        Instant now = Instant.now();

        if (video == null
                || !video.hasValidLease(attemptId, now)) {

            log.warn(
                    "Skipping failure update for video {} "
                            + "with attempt {} because ownership "
                            + "was lost or the video is unavailable",
                    videoId,
                    attemptId
            );

            return false;
        }

        int retryCount = video.getRetryCount();

        boolean retryable =
                failureClassifier.isRetryable(failure);

        String errorMessage =
                buildErrorMessage(failure);

        if (retryable && retryPolicy.canRetry(retryCount)) {

            Instant nextRetryAt =
                    retryPolicy.calculateNextRetryAt(
                            retryCount,
                            now
                    );

            video.scheduleRetry(
                    nextRetryAt,
                    errorMessage
            );

            log.warn(
                    "Scheduled retry {} of {} for video {} at {}",
                    video.getRetryCount(),
                    retryPolicy.getMaxRetries(),
                    videoId,
                    nextRetryAt
            );

            return true;
        }

        video.markPermanentlyFailed(errorMessage);

        log.error(
                "Video {} permanently failed after {} retries. "
                        + "Retryable: {}",
                videoId,
                retryCount,
                retryable
        );

        return true;
    }

    // 5. Preserve compatibility with existing failure callers

    @Transactional
    public boolean failVideoIfProcessing(
            UUID videoId,
            UUID attemptId
    ) {

        Objects.requireNonNull(
                videoId,
                "Video ID is required"
        );

        Objects.requireNonNull(
                attemptId,
                "Attempt ID is required"
        );

        Video video = videoRepository
                .findByIdForUpdate(videoId)
                .orElse(null);

        if (video == null
                || !video.hasValidLease(
                attemptId,
                Instant.now()
        )) {

            return false;
        }

        video.markPermanentlyFailed(
                "Video processing failed"
        );

        return true;
    }

    // 6. Renew the processing lease

    @Transactional
    public boolean renewLease(
            UUID videoId,
            UUID attemptId
    ) {

        Objects.requireNonNull(
                videoId,
                "Video ID is required"
        );

        Objects.requireNonNull(
                attemptId,
                "Attempt ID is required"
        );

        int affectedRows =
                videoRepository.renewLease(
                        videoId,
                        attemptId,
                        leaseDurationSeconds
                );

        return affectedRows == 1;
    }

    // 7. Store a safe failure description

    private String buildErrorMessage(Throwable failure) {

        String exceptionType =
                failure.getClass().getSimpleName();

        if (exceptionType.isBlank()) {

            return "Video processing failed";
        }

        return "Video processing failed ("
                + exceptionType
                + ")";
    }
}