package com.StreamForge.StreamForge.integration;

import com.StreamForge.StreamForge.processing.VideoProcessingHeartbeatService;
import com.StreamForge.StreamForge.processing.VideoProcessingStateService;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;

import java.sql.Timestamp;
import java.time.Instant;
import java.util.UUID;
import java.util.concurrent.TimeUnit;
import java.util.function.BooleanSupplier;

import static org.junit.jupiter.api.Assertions.*;

@SpringBootTest(properties = {
        "app.processing.auto-enabled=false",
        "app.processing.lease-duration-seconds=30",
        "app.processing.heartbeat-interval-ms=200"
})
class VideoProcessingHeartbeatIntegrationTests {

    @Autowired
    private VideoProcessingHeartbeatService heartbeatService;

    @Autowired
    private VideoProcessingStateService stateService;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    private UUID videoId;

    @BeforeEach
    void setUp() {

        videoId = UUID.randomUUID();

        jdbcTemplate.update("""
                INSERT INTO videos (
                    id,
                    title,
                    original_filename,
                    storage_key,
                    file_size,
                    content_type,
                    status,
                    created_at,
                    updated_at
                )
                VALUES (?, ?, ?, ?, ?, ?, ?,
                        CURRENT_TIMESTAMP,
                        CURRENT_TIMESTAMP)
                """,
                videoId,
                "Heartbeat Test",
                "input.mp4",
                videoId + ".mp4",
                1024L,
                "video/mp4",
                "UPLOADED"
        );
    }

    @AfterEach
    void cleanUp() {

        jdbcTemplate.update(
                "DELETE FROM videos WHERE id = ?",
                videoId
        );
    }

    private UUID claim() {

        return stateService.claimVideo(videoId)
                .orElseThrow(
                        () -> new AssertionError(
                                "Unable to claim video"
                        )
                );
    }

    private Instant getLeaseUntil() {

        Timestamp timestamp = jdbcTemplate.queryForObject(
                "SELECT lease_until FROM videos WHERE id = ?",
                Timestamp.class,
                videoId
        );

        assertNotNull(timestamp);

        return timestamp.toInstant();
    }

    private void waitUntil(BooleanSupplier condition)
            throws InterruptedException {

        long deadline = System.nanoTime()
                + TimeUnit.SECONDS.toNanos(5);

        while (System.nanoTime() < deadline) {

            if (condition.getAsBoolean()) {
                return;
            }

            Thread.sleep(50);
        }

        fail("Condition was not satisfied within 5 seconds");
    }

    @Test
    void shouldAutomaticallyRenewLease()
            throws InterruptedException {

        UUID attemptId = claim();

        Instant originalLease = getLeaseUntil();

        try (var heartbeat =
                     heartbeatService.startHeartbeat(
                             videoId,
                             attemptId
                     )) {

            waitUntil(
                    () -> getLeaseUntil().isAfter(originalLease)
            );

            assertFalse(heartbeat.isOwnershipLost());
            assertFalse(heartbeat.isStopped());
        }
    }

    @Test
    void shouldRejectIncorrectAttemptId() {

        UUID actualAttemptId = claim();

        UUID wrongAttemptId = UUID.randomUUID();

        Instant originalLease = getLeaseUntil();

        boolean renewed = stateService.renewLease(
                videoId,
                wrongAttemptId
        );

        assertFalse(renewed);

        assertEquals(originalLease, getLeaseUntil());

        assertTrue(
                stateService.renewLease(
                        videoId,
                        actualAttemptId
                )
        );
    }

    @Test
    void shouldRejectExpiredLease() {

        UUID attemptId = claim();

        jdbcTemplate.update("""
                UPDATE videos
                SET lease_until =
                    CURRENT_TIMESTAMP - INTERVAL '1 day'
                WHERE id = ?
                """,
                videoId
        );

        Instant expiredLease = getLeaseUntil();

        boolean renewed = stateService.renewLease(
                videoId,
                attemptId
        );

        assertFalse(renewed);

        assertEquals(expiredLease, getLeaseUntil());
    }

    @Test
    void shouldDetectOwnershipLoss()
            throws InterruptedException {

        UUID attemptId = claim();

        try (var heartbeat =
                     heartbeatService.startHeartbeat(
                             videoId,
                             attemptId
                     )) {

            UUID newAttemptId = UUID.randomUUID();

            jdbcTemplate.update("""
                    UPDATE videos
                    SET processing_attempt_id = ?
                    WHERE id = ?
                    """,
                    newAttemptId,
                    videoId
            );

            waitUntil(
                    () -> heartbeat.isOwnershipLost()
                            && heartbeat.isStopped()
            );

            assertTrue(heartbeat.isOwnershipLost());
            assertTrue(heartbeat.isStopped());
        }
    }

    @Test
    void shouldStopHeartbeatWhenClosed() {

        UUID attemptId = claim();

        var heartbeat =
                heartbeatService.startHeartbeat(
                        videoId,
                        attemptId
                );

        try {
            assertFalse(heartbeat.isStopped());
        } finally {
            heartbeat.close();
        }

        assertTrue(heartbeat.isStopped());
        assertFalse(heartbeat.isOwnershipLost());
    }
}