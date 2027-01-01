package com.StreamForge.StreamForge.processing;

import com.StreamForge.StreamForge.enums.VideoStatus;
import com.StreamForge.StreamForge.repository.VideoRepository;
import com.StreamForge.StreamForge.exception.VideoProcessingException;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.data.domain.PageRequest;

import java.util.List;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class VideoProcessingSchedulerTests {

    private VideoRepository videoRepository;
    private VideoProcessingOrchestrator orchestrator;
    private VideoProcessingScheduler scheduler;

    @BeforeEach
    void setUp() {

        videoRepository = mock(VideoRepository.class);
        orchestrator = mock(VideoProcessingOrchestrator.class);

        scheduler = new VideoProcessingScheduler(
                videoRepository,
                orchestrator
        );
    }

    @Test
    void shouldProcessPendingVideo() {

        UUID videoId = UUID.randomUUID();

        when(videoRepository.findPendingVideoIds(
                VideoStatus.UPLOADED,
                PageRequest.of(0, 1)
        )).thenReturn(List.of(videoId));

        scheduler.processPendingVideos();

        verify(orchestrator).process(videoId);
    }

    @Test
    void shouldDoNothingWhenNoVideosArePending() {

        when(videoRepository.findPendingVideoIds(
                VideoStatus.UPLOADED,
                PageRequest.of(0, 1)
        )).thenReturn(List.of());

        scheduler.processPendingVideos();

        verifyNoInteractions(orchestrator);
    }

    @Test
    void shouldHandleProcessingFailure() {

        UUID videoId = UUID.randomUUID();

        when(videoRepository.findPendingVideoIds(
                VideoStatus.UPLOADED,
                PageRequest.of(0, 1)
        )).thenReturn(List.of(videoId));

        when(orchestrator.process(videoId))
                .thenThrow(new VideoProcessingException(
                        "Simulated processing failure"
                ));

        assertDoesNotThrow(
                () -> scheduler.processPendingVideos()
        );

        verify(orchestrator).process(videoId);
    }
}