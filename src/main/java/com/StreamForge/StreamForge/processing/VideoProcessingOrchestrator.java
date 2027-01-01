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

    private final Path processedRoot;

    public VideoProcessingOrchestrator(
            VideoRepository videoRepository,
            StorageService storageService,
            VideoMetadataService metadataService,
            VideoProcessingService processingService,
            VideoProcessingStateService stateService,

            @Value("${app.hls.location}")
            String processedLocation
    ) {

        this.videoRepository = videoRepository;
        this.storageService = storageService;
        this.metadataService = metadataService;
        this.processingService = processingService;
        this.stateService = stateService;

        this.processedRoot = Path.of(processedLocation)
                .toAbsolutePath()
                .normalize();
    }

    public boolean process(UUID videoId) {

        // 1. Atomically claim the video

        if (!stateService.claimVideo(videoId)) {

            log.info(
                    "Skipping video {}: unable to claim",
                    videoId
            );

            return false;
        }

        try {

            // 2. Retrieve video metadata from database

            Video video = videoRepository.findById(videoId)
                    .orElseThrow(
                            () -> new VideoNotFoundException(videoId)
                    );

            // 3. Retrieve original video file

            Path inputPath = storageService
                    .load(video.getStorageKey())
                    .getFile()
                    .toPath();

            // 4. Extract technical metadata

            VideoMetadata metadata =
                    metadataService.extractMetadata(inputPath);

            // 5. Prepare processed storage root

            Files.createDirectories(processedRoot);

            Path outputDirectory = processedRoot.resolve(
                    videoId.toString()
            );

            // 6. Generate HLS output

            Path playlistPath =
                    processingService.processVideo(
                            inputPath,
                            outputDirectory
                    );

            Path expectedPlaylist =
                    outputDirectory.resolve("index.m3u8");

            if (!expectedPlaylist.equals(
                    playlistPath.toAbsolutePath().normalize()
            ) || !Files.isRegularFile(expectedPlaylist)) {

                throw new VideoProcessingException(
                        "Expected HLS playlist was not generated"
                );
            }

            // 7. Persist metadata and READY status

            String playlistKey =
                    videoId + "/index.m3u8";

            stateService.completeVideo(
                    videoId,
                    playlistKey,
                    metadata
            );

            log.info(
                    "Video {} processed successfully",
                    videoId
            );

            return true;

        } catch (IOException | RuntimeException ex) {

            // 8. Record processing failure

            log.error(
                    "Video processing failed for {}",
                    videoId,
                    ex
            );

            boolean interrupted = Thread.interrupted();

            try {

                stateService.failVideoIfProcessing(videoId);

            } catch (RuntimeException stateEx) {

                ex.addSuppressed(stateEx);

                log.error(
                        "Unable to record processing failure for {}",
                        videoId,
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
}