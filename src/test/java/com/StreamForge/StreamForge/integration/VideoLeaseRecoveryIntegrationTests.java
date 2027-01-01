package com.StreamForge.StreamForge.integration;

import com.StreamForge.StreamForge.processing.VideoLeaseRecoveryService;
import com.StreamForge.StreamForge.processing.VideoLeaseRecoveryService.Candidate;
import com.StreamForge.StreamForge.processing.VideoProcessingStateService;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;

import java.util.Map;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;

@SpringBootTest(properties = {
        "app.processing.auto-enabled=false",
        "app.processing.lease-duration-seconds=300",
        "app.processing.max-retries=3",
        "app.processing.retry-delay-seconds=60",
        "app.processing.max-retry-delay-seconds=900"
})
class VideoLeaseRecoveryIntegrationTests {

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


    @Autowired
    private VideoLeaseRecoveryService recovery;

    private void expire(Candidate c) {
        assertEquals(1, jdbc.update("""
                UPDATE videos SET lease_until = clock_timestamp() - INTERVAL '1 day'
                WHERE id = ? AND processing_attempt_id = ?
                """, videoId, c.attemptId()));
    }

    private void assertReleased(int retries, String status) {
        var data = row();
        assertEquals(status, data.get("status"));
        assertEquals(retries, data.get("retry_count"));
        assertNull(data.get("processing_attempt_id"));
        assertNull(data.get("lease_until"));
        assertNotNull(data.get("last_error"));
    }

    @Test
    void shouldScheduleExactlyOneRetryAndRejectEarlyClaims() {
        Candidate c = new Candidate(videoId, claim());
        expire(c);
        assertTrue(recovery.findExpiredAttempts().contains(c));
        assertTrue(recovery.recover(c));
        assertFalse(recovery.recover(c));
        assertReleased(1, "UPLOADED");
        assertEquals(Boolean.TRUE, jdbc.queryForObject("""
                SELECT next_retry_at > clock_timestamp() FROM videos WHERE id = ?
                """, Boolean.class, videoId));
        assertTrue(stateService.claimVideo(videoId).isEmpty());
    }

    @Test
    void shouldFailOnceRetriesAreExhausted() {
        jdbc.update("UPDATE videos SET retry_count = 3 WHERE id = ?", videoId);
        Candidate c = new Candidate(videoId, claim());
        expire(c);
        assertTrue(recovery.recover(c));
        assertReleased(3, "FAILED");
        assertNull(row().get("next_retry_at"));
        assertTrue(stateService.claimVideo(videoId).isEmpty());
    }

    @Test
    void shouldLeaveRenewedLeaseAlone() {
        Candidate c = new Candidate(videoId, claim());
        assertTrue(stateService.renewLease(videoId, c.attemptId()));
        var current = row();
        assertFalse(recovery.findExpiredAttempts().contains(c));
        assertFalse(recovery.recover(c));
        assertEquals(current, row());
    }

    @Test
    void shouldRejectOldCandidateEvenWhenNewAttemptAlsoExpired() {
        Candidate first = new Candidate(videoId, claim());
        expire(first);
        assertTrue(recovery.recover(first));
        jdbc.update("""
                UPDATE videos SET next_retry_at = clock_timestamp() - INTERVAL '1 day'
                WHERE id = ?
                """, videoId);
        Candidate second = new Candidate(videoId, claim());
        assertNotEquals(first, second);
        expire(second);
        var current = row();
        assertFalse(recovery.recover(first));
        assertEquals(current, row());
        assertTrue(recovery.recover(second));
        assertReleased(2, "UPLOADED");
    }
}
