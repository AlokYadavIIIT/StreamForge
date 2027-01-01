package com.StreamForge.StreamForge.processing;

import com.StreamForge.StreamForge.entity.Video;
import com.StreamForge.StreamForge.repository.VideoRepository;
import com.StreamForge.StreamForge.storage.StorageService;
import com.StreamForge.StreamForge.metadata.VideoMetadata;
import com.StreamForge.StreamForge.metadata.VideoMetadataService;
import com.StreamForge.StreamForge.exception.VideoNotFoundException;
import com.StreamForge.StreamForge.exception.VideoProcessingException;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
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

    private final Path processedRoot;

    public VideoProcessingOrchestrator(
            VideoRepository videoRepository,
            StorageService storageService,
            VideoMetadataService metadataService,
            VideoProcessingService processingService,
            VideoProcessingStateService stateService,
            VideoProcessingHeartbeatService heartbeatService,

            @Value("${app.hls.location}")
            String processedLocation
    ) {

        this.videoRepository = videoRepository;
        this.storageService = storageService;
        this.metadataService = metadataService;
        this.processingService = processingService;
        this.stateService = stateService;
        this.heartbeatService = heartbeatService;

        this.processedRoot = Path.of(processedLocation)
                .toAbsolutePath()
                .normalize();
    }

    public boolean process(UUID videoId) {

        // 1. Atomically claim the video with a lease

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

        // 2. Start automatic heartbeat renewal

        try (var heartbeat =
                     heartbeatService.startHeartbeat(
                             videoId,
                             attemptId
                     )) {

            // 3. Retrieve video from database

            Video video = videoRepository.findById(videoId)
                    .orElseThrow(
                            () -> new VideoNotFoundException(videoId)
                    );

            // 4. Retrieve original video file

            Path inputPath = storageService
                    .load(video.getStorageKey())
                    .getFile()
                    .toPath();

            // 5. Extract technical metadata

            VideoMetadata metadata =
                    metadataService.extractMetadata(inputPath);

            // 6. Verify ownership before FFmpeg execution

            if (heartbeat.isOwnershipLost()) {

                log.warn(
                        "Ownership lost before processing video {} "
                                + "with attempt {}",
                        videoId,
                        attemptId
                );

                return false;
            }

            // 7. Prepare processed storage root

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
            // 8. Generate HLS output

            Path playlistPath =
                    processingService.processVideo(
                            inputPath,
                            outputDirectory
                    );

            // 9. Verify ownership after FFmpeg execution

            if (heartbeat.isOwnershipLost()) {

                log.warn(
                        "Ownership lost after processing video {} "
                                + "with attempt {}",
                        videoId,
                        attemptId
                );

                return false;
            }

            // 10. Validate generated playlist

            Path expectedPlaylist =
                    outputDirectory.resolve("index.m3u8");

            if (playlistPath == null
                    || !expectedPlaylist.equals(
                    playlistPath.toAbsolutePath().normalize()
            )
                    || !Files.isRegularFile(expectedPlaylist)) {

                throw new VideoProcessingException(
                        "Expected HLS playlist was not generated"
                );
            }

            // 11. Prepare playlist key

            String playlistKey =
                    videoId + "/index.m3u8";

            // 12. Verify ownership before completion

            if (heartbeat.isOwnershipLost()) {

                log.warn(
                        "Ownership lost before completing video {} "
                                + "with attempt {}",
                        videoId,
                        attemptId
                );

                return false;
            }

            // 13. Persist metadata and READY status

            stateService.completeVideo(
                    videoId,
                    attemptId,
                    playlistKey,
                    metadata
            );

            log.info(
                    "Video {} processed successfully with attempt {}",
                    videoId,
                    attemptId
            );

            return true;

        } catch (IOException | RuntimeException ex) {

            // 14. Handle failure using the retry policy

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

                // 15. Restore thread interrupt status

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
}