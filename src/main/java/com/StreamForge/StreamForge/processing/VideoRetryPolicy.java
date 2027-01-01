package com.StreamForge.StreamForge.processing;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import java.time.Instant;
import java.util.Objects;
import java.util.concurrent.ThreadLocalRandom;

@Component
public class VideoRetryPolicy {

    private final int maxRetries;
    private final long baseDelaySeconds;
    private final long maxDelaySeconds;

    public VideoRetryPolicy(

            @Value("${app.processing.max-retries}")
            int maxRetries,

            @Value("${app.processing.retry-delay-seconds}")
            long baseDelaySeconds,

            @Value("${app.processing.max-retry-delay-seconds:900}")
            long maxDelaySeconds
    ) {

        if (maxRetries < 0) {
            throw new IllegalArgumentException(
                    "Maximum retries cannot be negative"
            );
        }

        if (baseDelaySeconds <= 0) {
            throw new IllegalArgumentException(
                    "Retry delay must be positive"
            );
        }

        if (maxDelaySeconds < baseDelaySeconds) {
            throw new IllegalArgumentException(
                    "Maximum delay cannot be smaller than base delay"
            );
        }

        this.maxRetries = maxRetries;
        this.baseDelaySeconds = baseDelaySeconds;
        this.maxDelaySeconds = maxDelaySeconds;
    }

    public boolean canRetry(int retryCount) {

        if (retryCount < 0) {
            throw new IllegalArgumentException(
                    "Retry count cannot be negative"
            );
        }

        return retryCount < maxRetries;
    }

    public long calculateDelaySeconds(int retryCount) {

        if (!canRetry(retryCount)) {
            throw new IllegalStateException(
                    "Maximum retries exceeded"
            );
        }

        long delay = baseDelaySeconds;

        for (int i = 0; i < retryCount; i++) {

            if (delay > maxDelaySeconds / 2) {
                return maxDelaySeconds;
            }

            delay *= 2;
        }

        return Math.min(delay, maxDelaySeconds);
    }

    public Instant calculateNextRetryAt(
            int retryCount,
            Instant now
    ) {

        Objects.requireNonNull(
                now,
                "Current time is required"
        );

        long delay = calculateDelaySeconds(retryCount);

        long maxJitter = Math.min(
                delay / 5,
                maxDelaySeconds - delay
        );

        long jitter = ThreadLocalRandom.current()
                .nextLong(maxJitter + 1);

        return now.plusSeconds(delay + jitter);
    }

    public int getMaxRetries() {
        return maxRetries;
    }
}