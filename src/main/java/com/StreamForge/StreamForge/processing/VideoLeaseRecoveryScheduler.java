package com.StreamForge.StreamForge.processing;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

@Component
@ConditionalOnProperty(name = "app.processing.auto-enabled", havingValue = "true")
public class VideoLeaseRecoveryScheduler {
    private static final Logger log = LoggerFactory.getLogger(VideoLeaseRecoveryScheduler.class);
    private final VideoLeaseRecoveryService recovery;

    public VideoLeaseRecoveryScheduler(VideoLeaseRecoveryService recovery) {
        this.recovery = recovery;
    }

    @Scheduled(fixedDelayString = "${app.processing.recovery-delay-ms:30000}")
    public void recoverExpiredLeases() {
        if (Thread.currentThread().isInterrupted()) {
            return;
        }
        for (var candidate : recovery.findExpiredAttempts()) {
            if (Thread.currentThread().isInterrupted()) {
                return;
            }
            try {
                if (recovery.recover(candidate)) {
                    log.info("Handled expired lease for video {} attempt {}",
                            candidate.videoId(), candidate.attemptId());
                }
            } catch (RuntimeException ex) {
                log.error("Cannot recover video {} attempt {}",
                        candidate.videoId(), candidate.attemptId(), ex);
            }
        }
    }
}
