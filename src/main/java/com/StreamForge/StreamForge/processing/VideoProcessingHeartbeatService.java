package com.StreamForge.StreamForge.processing;

import jakarta.annotation.PreDestroy;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

import java.util.Objects;
import java.util.UUID;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.ScheduledThreadPoolExecutor;
import java.util.concurrent.TimeUnit;

@Service
public class VideoProcessingHeartbeatService {

    private static final Logger log =
            LoggerFactory.getLogger(
                    VideoProcessingHeartbeatService.class
            );

    private final VideoProcessingStateService stateService;

    private final long heartbeatIntervalMs;

    private final ScheduledThreadPoolExecutor executor;

    public VideoProcessingHeartbeatService(
            VideoProcessingStateService stateService,

            @Value("${app.processing.heartbeat-interval-ms}")
            long heartbeatIntervalMs,

            @Value("${app.processing.lease-duration-seconds}")
            long leaseDurationSeconds
    ) {

        if (heartbeatIntervalMs <= 0) {
            throw new IllegalArgumentException(
                    "Heartbeat interval must be positive"
            );
        }

        if (heartbeatIntervalMs >=
                TimeUnit.SECONDS.toMillis(leaseDurationSeconds)) {

            throw new IllegalArgumentException(
                    "Heartbeat interval must be shorter than lease duration"
            );
        }

        this.stateService = stateService;
        this.heartbeatIntervalMs = heartbeatIntervalMs;

        this.executor = new ScheduledThreadPoolExecutor(
                1,
                runnable -> {
                    Thread thread = new Thread(
                            runnable,
                            "video-heartbeat"
                    );

                    thread.setDaemon(true);

                    return thread;
                }
        );

        this.executor.setRemoveOnCancelPolicy(true);
    }

    public HeartbeatHandle startHeartbeat(
            UUID videoId,
            UUID attemptId
    ) {

        Objects.requireNonNull(videoId, "Video ID is required");
        Objects.requireNonNull(attemptId, "Attempt ID is required");

        HeartbeatHandle handle = new HeartbeatHandle();

        ScheduledFuture<?> future =
                executor.scheduleWithFixedDelay(
                        () -> renewHeartbeat(
                                videoId,
                                attemptId,
                                handle
                        ),
                        heartbeatIntervalMs,
                        heartbeatIntervalMs,
                        TimeUnit.MILLISECONDS
                );

        handle.attach(future);

        log.info(
                "Heartbeat started for video {} with attempt {}",
                videoId,
                attemptId
        );

        return handle;
    }

    private void renewHeartbeat(
            UUID videoId,
            UUID attemptId,
            HeartbeatHandle handle
    ) {

        if (handle.isStopped()) {
            return;
        }

        try {

            boolean renewed = stateService.renewLease(
                    videoId,
                    attemptId
            );

            if (!renewed) {

                log.warn(
                        "Lease ownership lost for video {}, attempt {}",
                        videoId,
                        attemptId
                );

                handle.markOwnershipLost();

                return;
            }

            log.debug(
                    "Lease renewed for video {}, attempt {}",
                    videoId,
                    attemptId
            );

        } catch (RuntimeException ex) {

            log.error(
                    "Heartbeat renewal failed for video {}, attempt {}",
                    videoId,
                    attemptId,
                    ex
            );

            handle.markOwnershipLost();
        }
    }

    @PreDestroy
    public void shutdown() {

        executor.shutdownNow();

        log.info("Heartbeat executor shutting down");
    }

    public static final class HeartbeatHandle
            implements AutoCloseable {

        private ScheduledFuture<?> future;

        private volatile boolean ownershipLost;

        private volatile boolean stopped;

        private HeartbeatHandle() {
        }

        private synchronized void attach(
                ScheduledFuture<?> future
        ) {

            this.future = future;

            if (stopped) {
                future.cancel(false);
            }
        }

        private synchronized void markOwnershipLost() {

            if (stopped) {
                return;
            }

            ownershipLost = true;

            close();
        }

        public boolean isOwnershipLost() {
            return ownershipLost;
        }

        public boolean isStopped() {
            return stopped;
        }

        @Override
        public synchronized void close() {

            stopped = true;

            if (future != null) {
                future.cancel(false);
            }
        }
    }
}