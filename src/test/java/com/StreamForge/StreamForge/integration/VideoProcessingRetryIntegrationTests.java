package com.StreamForge.StreamForge.integration;

import com.StreamForge.StreamForge.exception.VideoMetadataExtractionException;
import com.StreamForge.StreamForge.exception.VideoProcessingException;
import com.StreamForge.StreamForge.metadata.VideoMetadata;
import com.StreamForge.StreamForge.processing.VideoProcessingStateService;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;

import java.time.Instant;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.TimeoutException;

import static org.junit.jupiter.api.Assertions.*;

@SpringBootTest(properties = {
        "app.processing.auto-enabled=false",
        "app.processing.lease-duration-seconds=300",
        "app.processing.max-retries=3",
        "app.processing.retry-delay-seconds=60",
        "app.processing.max-retry-delay-seconds=900"
})
class VideoProcessingRetryIntegrationTests {

    @Autowired
    private VideoProcessingStateService stateService;

    @Autowired
    private JdbcTemplate jdbc;

    private final UUID videoId = UUID.randomUUID();

    @BeforeEach
    void insertUploadedVideo() {
        jdbc.update("""
                INSERT INTO videos (id, title, original_filename, storage_key,
                    file_size, content_type, status, created_at, updated_at)
                VALUES (?, 'Processing retry test', 'input.mp4', ?, 1024,
                    'video/mp4', 'UPLOADED', CURRENT_TIMESTAMP, CURRENT_TIMESTAMP)
                """, videoId, videoId + ".mp4");
    }

    @AfterEach
    void removeTestVideo() {
        jdbc.update("DELETE FROM videos WHERE id = ?", videoId);
    }

    private UUID claim() {
        return stateService.claimVideo(videoId).orElseThrow();
    }

    private Map<String, Object> row() {
        return jdbc.queryForMap("""
                SELECT status, retry_count, next_retry_at, last_error,
                       processing_attempt_id, lease_until, hls_playlist_key
                FROM videos WHERE id = ?
                """, videoId);
    }

    private VideoProcessingException timeout() {
        return new VideoProcessingException(
                "Video processing timed out", new TimeoutException("FFmpeg deadline")
        );
    }

    private void assertReleased(String status, int retries) {
        var video = row();
        assertEquals(status, video.get("status"));
        assertEquals(retries, video.get("retry_count"));
        assertNull(video.get("processing_attempt_id"));
        assertNull(video.get("lease_until"));
        if (!"UPLOADED".equals(status)) {
            assertNull(video.get("next_retry_at"));
        }
        if ("READY".equals(status)) {
            assertNull(video.get("last_error"));
        } else {
            assertFalse(assertInstanceOf(String.class, video.get("last_error")).isBlank());
        }
    }

    private void makeRetryDue() {
        // Move only this fixture's deadline so the suite never sleeps.
        assertEquals(1, jdbc.update("""
                UPDATE videos SET next_retry_at = CURRENT_TIMESTAMP - INTERVAL '1 day'
                WHERE id = ? AND status = 'UPLOADED' AND next_retry_at IS NOT NULL
                """, videoId));
    }

    @Test
    void shouldScheduleNestedFFprobeTimeoutAndBlockEarlyClaim() {
        UUID attempt = claim();
        var failure = new VideoMetadataExtractionException(
                "FFprobe execution timed out", new TimeoutException("FFprobe deadline")
        );
        assertTrue(stateService.handleProcessingFailure(videoId, attempt, failure));
        assertReleased("UPLOADED", 1);
        Instant deadline = jdbc.queryForObject(
                "SELECT next_retry_at FROM videos WHERE id = ?",
                (rs, i) -> rs.getTimestamp(1).toInstant(), videoId
        );
        assertNotNull(deadline);
        assertTrue(deadline.isAfter(Instant.now()));
        assertTrue(stateService.claimVideo(videoId).isEmpty());
    }

    @Test
    void shouldFailAfterInitialAttemptAndThreeRetries() {
        for (int count = 1; count <= 3; count++) {
            UUID attempt = claim();
            assertTrue(stateService.handleProcessingFailure(videoId, attempt, timeout()));
            assertReleased("UPLOADED", count);
            assertTrue(stateService.claimVideo(videoId).isEmpty());
            makeRetryDue();
        }
        UUID lastAttempt = claim();
        assertTrue(stateService.handleProcessingFailure(videoId, lastAttempt, timeout()));
        assertReleased("FAILED", 3);
        assertTrue(stateService.claimVideo(videoId).isEmpty());
    }

    @Test
    void shouldFailInvalidMetadataImmediately() {
        assertTrue(stateService.handleProcessingFailure(videoId, claim(),
                new VideoMetadataExtractionException("Invalid video duration")));
        assertReleased("FAILED", 0);
        assertTrue(stateService.claimVideo(videoId).isEmpty());
    }

    @Test
    void shouldClearErrorAndLeaseAfterSuccessfulRetry() {
        UUID first = claim();
        assertTrue(stateService.handleProcessingFailure(videoId, first, timeout()));
        assertReleased("UPLOADED", 1);
        makeRetryDue();
        UUID second = claim();
        assertNotEquals(first, second);
        assertNull(row().get("next_retry_at"));
        String key = videoId + "/index.m3u8";
        stateService.completeVideo(videoId, second, key,
                new VideoMetadata(3000L, 320, 240, "h264"));
        assertReleased("READY", 1);
        assertEquals(
                videoId + "/" + second + "/index.m3u8",
                row().get("hls_playlist_key")
        );
    }

    @Test
    void shouldIgnoreDuplicateFailureAndStaleAttempt() {
        UUID first = claim();
        assertTrue(stateService.handleProcessingFailure(videoId, first, timeout()));
        var scheduled = row();
        assertFalse(stateService.handleProcessingFailure(videoId, first, timeout()));
        assertEquals(scheduled, row());
        makeRetryDue();
        UUID second = claim();
        var active = row();
        assertEquals(second, active.get("processing_attempt_id"));
        assertFalse(stateService.handleProcessingFailure(videoId, first, timeout()));
        assertEquals(active, row());
    }

    @Test
    void shouldRejectFailureAfterLeaseExpiry() {
        UUID owner = claim();
        assertEquals(1, jdbc.update("""
                UPDATE videos SET lease_until = CURRENT_TIMESTAMP - INTERVAL '1 day'
                WHERE id = ? AND processing_attempt_id = ?
                """, videoId, owner));
        var expired = row();
        assertFalse(stateService.handleProcessingFailure(videoId, owner, timeout()));
        assertEquals(expired, row());
    }
}
