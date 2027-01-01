package com.StreamForge.StreamForge.processing;

import com.StreamForge.StreamForge.enums.VideoStatus;
import com.StreamForge.StreamForge.repository.VideoRepository;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.data.domain.PageRequest;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import java.util.List;
import java.util.UUID;

@Component
@ConditionalOnProperty(
        name = "app.processing.auto-enabled",
        havingValue = "true"
)
public class VideoProcessingScheduler {

    private static final Logger log =
            LoggerFactory.getLogger(
                    VideoProcessingScheduler.class
            );

    private final VideoRepository videoRepository;

    private final VideoProcessingOrchestrator orchestrator;

    public VideoProcessingScheduler(
            VideoRepository videoRepository,
            VideoProcessingOrchestrator orchestrator
    ) {

        this.videoRepository = videoRepository;
        this.orchestrator = orchestrator;
    }

    @Scheduled(
            fixedDelayString =
                    "${app.processing.poll-delay-ms}"
    )
    public void processPendingVideos() {

        if (Thread.currentThread().isInterrupted()) {
            return;
        }

        List<UUID> pendingVideoIds =
                videoRepository.findPendingVideoIds(
                        VideoStatus.UPLOADED,
                        PageRequest.of(0, 1)
                );

        for (UUID videoId : pendingVideoIds) {

            try {

                orchestrator.process(videoId);

            } catch (RuntimeException ex) {

                log.error(
                        "Scheduled processing failed for video {}",
                        videoId,
                        ex
                );
            }
        }
    }
}