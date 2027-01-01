package com.StreamForge.StreamForge.processing;

import com.StreamForge.StreamForge.entity.Video;
import com.StreamForge.StreamForge.repository.VideoRepository;
import com.StreamForge.StreamForge.storage.StorageService;
import com.StreamForge.StreamForge.metadata.VideoMetadata;
import com.StreamForge.StreamForge.metadata.VideoMetadataService;
import com.StreamForge.StreamForge.exception.VideoProcessingException;
import com.StreamForge.StreamForge.exception.VideoMetadataExtractionException;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import org.mockito.InOrder;
import org.springframework.core.io.FileSystemResource;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Optional;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class VideoProcessingOrchestratorTests {

    @TempDir
    Path tempDir;

    private VideoRepository videoRepository;
    private StorageService storageService;
    private VideoMetadataService metadataService;
    private VideoProcessingService processingService;
    private VideoProcessingStateService stateService;

    private VideoProcessingOrchestrator orchestrator;

    private UUID videoId;
    private Path processedRoot;
    private Path inputPath;
    private Path outputDirectory;

    private final VideoMetadata metadata =
            new VideoMetadata(3000L, 320, 240, "h264");

    @BeforeEach
    void setUp() {

        videoRepository = mock(VideoRepository.class);
        storageService = mock(StorageService.class);
        metadataService = mock(VideoMetadataService.class);
        processingService = mock(VideoProcessingService.class);
        stateService = mock(VideoProcessingStateService.class);

        videoId = UUID.randomUUID();

        processedRoot = tempDir.resolve("processed");

        inputPath = tempDir.resolve("input.mp4");

        outputDirectory = processedRoot.resolve(
                videoId.toString()
        );

        orchestrator = new VideoProcessingOrchestrator(
                videoRepository,
                storageService,
                metadataService,
                processingService,
                stateService,
                processedRoot.toString()
        );
    }

    private void prepareClaimedVideo() throws Exception {

        Files.writeString(inputPath, "Test video");

        Video video = mock(Video.class);

        String storageKey = videoId + ".mp4";

        when(video.getStorageKey())
                .thenReturn(storageKey);

        when(stateService.claimVideo(videoId))
                .thenReturn(true);

        when(videoRepository.findById(videoId))
                .thenReturn(Optional.of(video));

        when(storageService.load(storageKey))
                .thenReturn(new FileSystemResource(inputPath));
    }

    private void mockSuccessfulProcessing() {

        when(metadataService.extractMetadata(inputPath))
                .thenReturn(metadata);

        when(processingService.processVideo(
                inputPath,
                outputDirectory
        )).thenAnswer(invocation -> {

            Files.createDirectory(outputDirectory);

            return Files.writeString(
                    outputDirectory.resolve("index.m3u8"),
                    "#EXTM3U\n#EXT-X-ENDLIST\n"
            );
        });
    }

    @Test
    void shouldProcessVideoSuccessfully()
            throws Exception {

        prepareClaimedVideo();
        mockSuccessfulProcessing();

        assertTrue(orchestrator.process(videoId));

        InOrder order = inOrder(
                stateService,
                storageService,
                metadataService,
                processingService
        );

        order.verify(stateService).claimVideo(videoId);

        order.verify(storageService)
                .load(videoId + ".mp4");

        order.verify(metadataService)
                .extractMetadata(inputPath);

        order.verify(processingService)
                .processVideo(inputPath, outputDirectory);

        order.verify(stateService).completeVideo(
                videoId,
                videoId + "/index.m3u8",
                metadata
        );

        verify(stateService, never())
                .failVideoIfProcessing(videoId);
    }

    @Test
    void shouldSkipAlreadyClaimedVideo() {

        when(stateService.claimVideo(videoId))
                .thenReturn(false);

        assertFalse(orchestrator.process(videoId));

        verifyNoInteractions(
                videoRepository,
                storageService,
                metadataService,
                processingService
        );
    }

    @Test
    void shouldHandleMetadataExtractionFailure()
            throws Exception {

        prepareClaimedVideo();

        when(metadataService.extractMetadata(inputPath))
                .thenThrow(
                        new VideoMetadataExtractionException(
                                "Simulated FFprobe failure"
                        )
                );

        assertThrows(
                VideoProcessingException.class,
                () -> orchestrator.process(videoId)
        );

        verify(stateService)
                .failVideoIfProcessing(videoId);

        verifyNoInteractions(processingService);

        verify(stateService, never())
                .completeVideo(any(), anyString(), any());
    }

    @Test
    void shouldHandleFFmpegFailure()
            throws Exception {

        prepareClaimedVideo();

        when(metadataService.extractMetadata(inputPath))
                .thenReturn(metadata);

        when(processingService.processVideo(
                inputPath,
                outputDirectory
        )).thenThrow(
                new VideoProcessingException(
                        "Simulated FFmpeg failure"
                )
        );

        assertThrows(
                VideoProcessingException.class,
                () -> orchestrator.process(videoId)
        );

        verify(stateService)
                .failVideoIfProcessing(videoId);

        verify(stateService, never())
                .completeVideo(any(), anyString(), any());
    }

    @Test
    void shouldRejectMissingPlaylist()
            throws Exception {

        prepareClaimedVideo();

        when(metadataService.extractMetadata(inputPath))
                .thenReturn(metadata);

        when(processingService.processVideo(
                inputPath,
                outputDirectory
        )).thenReturn(
                outputDirectory.resolve("index.m3u8")
        );

        assertThrows(
                VideoProcessingException.class,
                () -> orchestrator.process(videoId)
        );

        verify(stateService)
                .failVideoIfProcessing(videoId);

        verify(stateService, never())
                .completeVideo(any(), anyString(), any());
    }

    @Test
    void shouldPreserveFilesWhenCompletionFails()
            throws Exception {

        prepareClaimedVideo();
        mockSuccessfulProcessing();

        doThrow(new IllegalStateException(
                "Simulated database failure"
        )).when(stateService).completeVideo(
                videoId,
                videoId + "/index.m3u8",
                metadata
        );

        assertThrows(
                VideoProcessingException.class,
                () -> orchestrator.process(videoId)
        );

        verify(stateService)
                .failVideoIfProcessing(videoId);

        assertTrue(Files.exists(
                outputDirectory.resolve("index.m3u8")
        ));
    }
}