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
import java.util.concurrent.TimeoutException;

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
    private VideoProcessingHeartbeatService heartbeatService;

    private VideoProcessingHeartbeatService.HeartbeatHandle
            heartbeatHandle;

    private VideoProcessingOrchestrator orchestrator;

    private UUID videoId;
    private UUID attemptId;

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

        heartbeatService =
                mock(VideoProcessingHeartbeatService.class);

        heartbeatHandle =
                mock(VideoProcessingHeartbeatService.HeartbeatHandle.class);

        videoId = UUID.randomUUID();
        attemptId = UUID.randomUUID();

        processedRoot = tempDir.resolve("processed");

        inputPath = tempDir.resolve("input.mp4");
        outputDirectory = processedRoot
                .resolve(videoId.toString())
                .resolve(attemptId.toString());

        orchestrator = new VideoProcessingOrchestrator(
                videoRepository,
                storageService,
                metadataService,
                processingService,
                stateService,
                heartbeatService,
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
                .thenReturn(Optional.of(attemptId));

        when(heartbeatService.startHeartbeat(
                videoId,
                attemptId
        )).thenReturn(heartbeatHandle);

        when(heartbeatHandle.isOwnershipLost())
                .thenReturn(false);

        when(videoRepository.findById(videoId))
                .thenReturn(Optional.of(video));

        when(storageService.load(storageKey))
                .thenReturn(new FileSystemResource(inputPath));

        when(stateService.handleProcessingFailure(
                eq(videoId),
                eq(attemptId),
                any(Throwable.class)
        )).thenReturn(true);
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
                heartbeatService,
                storageService,
                metadataService,
                processingService,
                heartbeatHandle
        );

        order.verify(stateService)
                .claimVideo(videoId);

        order.verify(heartbeatService)
                .startHeartbeat(videoId, attemptId);

        order.verify(storageService)
                .load(videoId + ".mp4");

        order.verify(metadataService)
                .extractMetadata(inputPath);

        order.verify(processingService)
                .processVideo(inputPath, outputDirectory);

        order.verify(stateService).completeVideo(
                videoId,
                attemptId,
                videoId + "/index.m3u8",
                metadata
        );

        order.verify(heartbeatHandle).close();

        verify(stateService, never())
                .handleProcessingFailure(any(), any(), any());
    }

    @Test
    void shouldSkipAlreadyClaimedVideo() {

        when(stateService.claimVideo(videoId))
                .thenReturn(Optional.empty());

        assertFalse(orchestrator.process(videoId));

        verify(stateService).claimVideo(videoId);

        verifyNoMoreInteractions(stateService);

        verifyNoInteractions(
                videoRepository,
                storageService,
                metadataService,
                processingService,
                heartbeatService,
                heartbeatHandle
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

        VideoProcessingException thrown = assertThrows(
                VideoProcessingException.class,
                () -> orchestrator.process(videoId)
        );

        verify(stateService)
                .handleProcessingFailure(
                        eq(videoId), eq(attemptId), same(thrown.getCause())
                );

        verifyNoInteractions(processingService);

        verify(stateService, never())
                .completeVideo(any(), any(), any(), any());

        verify(heartbeatHandle).close();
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

        VideoProcessingException thrown = assertThrows(
                VideoProcessingException.class,
                () -> orchestrator.process(videoId)
        );

        verify(stateService)
                .handleProcessingFailure(
                        eq(videoId), eq(attemptId), same(thrown.getCause())
                );

        verify(stateService, never())
                .completeVideo(any(), any(), any(), any());

        verify(heartbeatHandle).close();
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

        VideoProcessingException thrown = assertThrows(
                VideoProcessingException.class,
                () -> orchestrator.process(videoId)
        );

        verify(stateService)
                .handleProcessingFailure(
                        eq(videoId), eq(attemptId), same(thrown.getCause())
                );

        verify(stateService, never())
                .completeVideo(any(), any(), any(), any());

        verify(heartbeatHandle).close();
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
                attemptId,
                videoId + "/index.m3u8",
                metadata
        );

        VideoProcessingException thrown = assertThrows(
                VideoProcessingException.class,
                () -> orchestrator.process(videoId)
        );

        verify(stateService)
                .handleProcessingFailure(
                        eq(videoId), eq(attemptId), same(thrown.getCause())
                );

        assertTrue(Files.exists(
                outputDirectory.resolve("index.m3u8")
        ));

        verify(heartbeatHandle).close();
    }

    @Test
    void shouldStopProcessingWhenOwnershipIsLost()
            throws Exception {

        prepareClaimedVideo();

        when(metadataService.extractMetadata(inputPath))
                .thenReturn(metadata);

        when(heartbeatHandle.isOwnershipLost())
                .thenReturn(true);

        assertFalse(orchestrator.process(videoId));

        verifyNoInteractions(processingService);

        verify(stateService, never())
                .completeVideo(any(), any(), any(), any());

        verify(stateService, never())
                .handleProcessingFailure(any(), any(), any());

        verify(heartbeatHandle).close();
    }

    @Test
    void shouldRejectCompletionWhenOwnershipLostAfterFFmpeg()
            throws Exception {

        prepareClaimedVideo();
        mockSuccessfulProcessing();

        when(heartbeatHandle.isOwnershipLost())
                .thenReturn(false, true);

        assertFalse(orchestrator.process(videoId));

        verify(processingService)
                .processVideo(inputPath, outputDirectory);

        verify(stateService, never())
                .completeVideo(any(), any(), any(), any());

        verify(stateService, never())
                .handleProcessingFailure(any(), any(), any());

        verify(heartbeatHandle).close();
    }

    @Test
    void shouldRejectOwnershipLossImmediatelyBeforeCompletion()
            throws Exception {

        prepareClaimedVideo();
        mockSuccessfulProcessing();

        when(heartbeatHandle.isOwnershipLost())
                .thenReturn(false, false, true);

        assertFalse(orchestrator.process(videoId));

        verify(processingService)
                .processVideo(inputPath, outputDirectory);

        verify(stateService, never())
                .completeVideo(any(), any(), any(), any());

        verify(stateService, never())
                .handleProcessingFailure(any(), any(), any());

        verify(heartbeatHandle).close();
    }

    @Test
    void shouldForwardOriginalFFprobeTimeoutToRetryHandler() throws Exception {
        prepareClaimedVideo();
        TimeoutException timeout = new TimeoutException("FFprobe exceeded deadline");
        var failure = new VideoMetadataExtractionException(
                "FFprobe execution timed out", timeout
        );
        when(metadataService.extractMetadata(inputPath)).thenThrow(failure);

        VideoProcessingException thrown = assertThrows(
                VideoProcessingException.class, () -> orchestrator.process(videoId)
        );

        assertSame(failure, thrown.getCause());
        assertSame(timeout, failure.getCause());
        InOrder order = inOrder(heartbeatHandle, stateService);
        order.verify(heartbeatHandle).close();
        order.verify(stateService).handleProcessingFailure(
                eq(videoId), eq(attemptId), same(failure)
        );
        verifyNoInteractions(processingService);
        verify(stateService, never()).completeVideo(any(), any(), any(), any());
    }

    @Test
    void shouldPreserveFFmpegFailureWhenFailureUpdateThrows() throws Exception {
        prepareClaimedVideo();
        var failure = new VideoProcessingException(
                "Video processing timed out", new TimeoutException("FFmpeg timeout")
        );
        var databaseFailure = new IllegalStateException("Database unavailable");
        when(metadataService.extractMetadata(inputPath)).thenReturn(metadata);
        when(processingService.processVideo(inputPath, outputDirectory))
                .thenThrow(failure);
        when(stateService.handleProcessingFailure(
                eq(videoId), eq(attemptId), same(failure)
        )).thenThrow(databaseFailure);

        VideoProcessingException thrown = assertThrows(
                VideoProcessingException.class, () -> orchestrator.process(videoId)
        );

        assertSame(failure, thrown.getCause());
        assertArrayEquals(new Throwable[]{databaseFailure}, failure.getSuppressed());
        verify(heartbeatHandle).close();
        verify(stateService, never()).completeVideo(any(), any(), any(), any());
    }

    @Test
    void shouldRespectRejectedFailureUpdateAfterOwnershipLoss() throws Exception {
        prepareClaimedVideo();
        var failure = new VideoMetadataExtractionException("Probe failed");
        when(metadataService.extractMetadata(inputPath)).thenThrow(failure);
        when(stateService.handleProcessingFailure(
                eq(videoId), eq(attemptId), same(failure)
        )).thenReturn(false);

        VideoProcessingException thrown = assertThrows(
                VideoProcessingException.class, () -> orchestrator.process(videoId)
        );

        assertSame(failure, thrown.getCause());
        verify(stateService).claimVideo(videoId);
        verify(stateService).handleProcessingFailure(
                eq(videoId), eq(attemptId), same(failure)
        );
        verifyNoMoreInteractions(stateService);
        verify(heartbeatHandle).close();
        verifyNoInteractions(processingService);
    }
}
