package com.StreamForge.StreamForge.processing;

import com.StreamForge.StreamForge.entity.Video;
import com.StreamForge.StreamForge.repository.VideoRepository;
import com.StreamForge.StreamForge.storage.StorageService;

import com.StreamForge.StreamForge.metadata.VideoMetadata;
import com.StreamForge.StreamForge.metadata.VideoMetadataService;

import com.StreamForge.StreamForge.thumbnail.ThumbnailGenerationService;

import com.StreamForge.StreamForge.exception.ThumbnailGenerationException;
import com.StreamForge.StreamForge.exception.VideoNotFoundException;
import com.StreamForge.StreamForge.exception.VideoProcessingException;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.LinkOption;
import java.util.Optional;
import java.util.UUID;

@Service
public class VideoProcessingOrchestrator {

    private static final Logger log =
            LoggerFactory.getLogger(
                    VideoProcessingOrchestrator.class
            );

    private final VideoRepository videoRepository;
    private final StorageService storageService;
    private final VideoMetadataService metadataService;
    private final VideoProcessingService processingService;
    private final VideoProcessingStateService stateService;
    private final VideoProcessingHeartbeatService heartbeatService;

    private final ThumbnailGenerationService thumbnailService;

    private final Path processedRoot;

    public VideoProcessingOrchestrator(
            VideoRepository videoRepository,
            StorageService storageService,
            VideoMetadataService metadataService,
            VideoProcessingService processingService,
            VideoProcessingStateService stateService,
            VideoProcessingHeartbeatService heartbeatService,
            ThumbnailGenerationService thumbnailService,

            @Value("${app.hls.location}")
            String processedLocation
    ) {

        this.videoRepository = videoRepository;
        this.storageService = storageService;
        this.metadataService = metadataService;
        this.processingService = processingService;
        this.stateService = stateService;
        this.heartbeatService = heartbeatService;
        this.thumbnailService = thumbnailService;

        this.processedRoot = Path.of(processedLocation)
                .toAbsolutePath()
                .normalize();
    }

    public boolean process(UUID videoId) {

        // 1. Atomically claim the video.

        Optional<UUID> claim =
                stateService.claimVideo(videoId);

        if (claim.isEmpty()) {

            log.info(
                    "Skipping video {}: unable to claim",
                    videoId
            );

            return false;
        }

        UUID attemptId = claim.get();

        log.info(
                "Processing video {} with attempt {}",
                videoId,
                attemptId
        );

        // 2. Start automatic heartbeat renewal.

        try (var heartbeat =
                     heartbeatService.startHeartbeat(
                             videoId,
                             attemptId
                     )) {

            // 3. Retrieve video.

            Video video = videoRepository.findById(videoId)
                    .orElseThrow(
                            () -> new VideoNotFoundException(videoId)
                    );

            // 4. Retrieve original video.

            Path inputPath = storageService
                    .load(video.getStorageKey())
                    .getFile()
                    .toPath();

            // 5. Extract technical metadata.

            VideoMetadata metadata =
                    metadataService.extractMetadata(inputPath);

            // 6. Verify ownership.

            if (heartbeat.isOwnershipLost()) {

                log.warn(
                        "Ownership lost before processing video {} "
                                + "with attempt {}",
                        videoId,
                        attemptId
                );

                return false;
            }

            verifyNotInterrupted();

            // 7. Prepare isolated output directory.

            Files.createDirectories(processedRoot);

            Path videoRoot = processedRoot.resolve(
                    videoId.toString()
            );

            Files.createDirectories(videoRoot);

            if (Files.isSymbolicLink(videoRoot)
                    || !videoRoot.toRealPath().equals(
                    processedRoot.toRealPath()
                            .resolve(videoId.toString())
            )) {

                throw new VideoProcessingException(
                        "Invalid processing directory"
                );
            }

            Path outputDirectory = videoRoot.resolve(
                    attemptId.toString()
            );

            // 8. Generate adaptive HLS output.

            Path playlistPath =
                    processingService.processVideo(
                            inputPath,
                            outputDirectory
                    );

            // 9. Verify ownership after HLS processing.

            if (heartbeat.isOwnershipLost()) {

                log.warn(
                        "Ownership lost after processing video {} "
                                + "with attempt {}",
                        videoId,
                        attemptId
                );

                return false;
            }

            verifyNotInterrupted();

            // 10. Validate generated master playlist.

            Path expectedPlaylist =
                    outputDirectory.resolve("index.m3u8");

            if (playlistPath == null
                    || !expectedPlaylist.equals(
                    playlistPath.toAbsolutePath().normalize()
            )
                    || !Files.isRegularFile(
                    expectedPlaylist,
                    LinkOption.NOFOLLOW_LINKS
            )) {

                throw new VideoProcessingException(
                        "Expected HLS playlist was not generated"
                );
            }

            // 11. Generate optional thumbnail.

            boolean thumbnailAvailable =
                    generateOptionalThumbnail(
                            videoId,
                            inputPath,
                            outputDirectory,
                            metadata.durationMillis()
                    );

            // 12. Verify ownership after thumbnail generation.

            if (heartbeat.isOwnershipLost()) {

                log.warn(
                        "Ownership lost after thumbnail generation "
                                + "for video {} with attempt {}",
                        videoId,
                        attemptId
                );

                return false;
            }

            verifyNotInterrupted();

            // 13. Prepare playlist key.

            String playlistKey =
                    videoId + "/index.m3u8";

            // 14. Publish HLS and thumbnail metadata atomically.

            stateService.completeVideo(
                    videoId,
                    attemptId,
                    playlistKey,
                    metadata,
                    thumbnailAvailable
            );

            log.info(
                    "Video {} processed successfully with attempt {}. "
                            + "Thumbnail available: {}",
                    videoId,
                    attemptId,
                    thumbnailAvailable
            );

            return true;

        } catch (IOException | RuntimeException ex) {

            // 15. Handle processing failure using retry policy.

            log.error(
                    "Video processing failed for {} with attempt {}",
                    videoId,
                    attemptId,
                    ex
            );

            boolean interrupted = Thread.interrupted();

            try {

                boolean failureHandled =
                        stateService.handleProcessingFailure(
                                videoId,
                                attemptId,
                                ex
                        );

                if (!failureHandled) {

                    log.warn(
                            "Failure update skipped for video {} "
                                    + "with attempt {} because ownership "
                                    + "was lost or video is unavailable",
                            videoId,
                            attemptId
                    );
                }

            } catch (RuntimeException stateEx) {

                if (stateEx != ex) {
                    ex.addSuppressed(stateEx);
                }

                log.error(
                        "Unable to record processing failure "
                                + "for video {} with attempt {}",
                        videoId,
                        attemptId,
                        stateEx
                );

            } finally {

                if (interrupted) {
                    Thread.currentThread().interrupt();
                }
            }

            throw new VideoProcessingException(
                    "Video processing failed",
                    ex
            );
        }
    }

    private boolean generateOptionalThumbnail(
            UUID videoId,
            Path inputPath,
            Path outputDirectory,
            long durationMillis
    ) throws IOException {

        try {

            Path thumbnail = thumbnailService.generateThumbnail(
                    inputPath,
                    outputDirectory,
                    durationMillis
            );

            Path expectedThumbnail =
                    outputDirectory.resolve("thumbnail.jpg");

            if (thumbnail == null
                    || !expectedThumbnail.equals(
                    thumbnail.toAbsolutePath().normalize()
            )
                    || !Files.isRegularFile(
                    expectedThumbnail,
                    LinkOption.NOFOLLOW_LINKS
            )
                    || Files.size(expectedThumbnail) == 0) {

                throw new ThumbnailGenerationException(
                        "Expected thumbnail was not generated"
                );
            }

            return true;

        } catch (ThumbnailGenerationException | IOException ex) {

            // Never swallow a thread interruption.

            if (Thread.currentThread().isInterrupted()
                    || ex.getCause() instanceof InterruptedException) {

                Thread.currentThread().interrupt();

                throw ex;
            }

            // Do not publish if temporary output may still be written.

            Path temporaryThumbnail =
                    outputDirectory.resolve("thumbnail.part.jpg");

            if (!Files.notExists(
                    temporaryThumbnail,
                    LinkOption.NOFOLLOW_LINKS
            )) {

                throw new VideoProcessingException(
                        "Incomplete thumbnail could not be cleaned up",
                        ex
                );
            }

            // Ordinary thumbnail failure is non-fatal.

            log.warn(
                    "Thumbnail generation failed for video {}. "
                            + "Continuing without thumbnail",
                    videoId,
                    ex
            );

            return false;
        }
    }

    private void verifyNotInterrupted() {

        if (Thread.currentThread().isInterrupted()) {

            throw new VideoProcessingException(
                    "Video processing interrupted",
                    new InterruptedException(
                            "Processing thread was interrupted"
                    )
            );
        }
    }
}