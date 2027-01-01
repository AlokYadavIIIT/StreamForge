package com.StreamForge.StreamForge.processing;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;
import java.util.UUID;

@Service
public class VideoLeaseRecoveryService {
    private final JdbcTemplate jdbc;
    private final VideoRetryPolicy policy;

    public VideoLeaseRecoveryService(JdbcTemplate jdbc, VideoRetryPolicy policy) {
        this.jdbc = jdbc;
        this.policy = policy;
    }

    public record Candidate(UUID videoId, UUID attemptId) {}

    public List<Candidate> findExpiredAttempts() {
        return jdbc.query("""
                SELECT id, processing_attempt_id
                FROM videos
                WHERE status = 'PROCESSING'
                  AND processing_attempt_id IS NOT NULL
                  AND lease_until <= CURRENT_TIMESTAMP
                ORDER BY lease_until, id
                LIMIT 50
                """, (rs, i) -> new Candidate(rs.getObject(1, UUID.class),
                rs.getObject(2, UUID.class)));
    }

    // Each scheduler invocation of this method has its own short transaction.
    @Transactional
    public boolean recover(Candidate candidate) {
        List<Integer> counts = jdbc.query("""
                SELECT retry_count FROM videos
                WHERE id = ? AND processing_attempt_id = ?
                  AND status = 'PROCESSING' AND lease_until <= clock_timestamp()
                FOR UPDATE SKIP LOCKED
                """, (rs, i) -> rs.getInt(1), candidate.videoId(), candidate.attemptId());
        if (counts.isEmpty()) {
            return false;
        }

        int count = counts.getFirst();
        boolean retry = policy.canRetry(count);
        long delay = retry ? policy.calculateDelaySeconds(count) : 0L;
        return jdbc.update("""
                UPDATE videos
                SET status = ?,
                    processing_attempt_id = NULL,
                    lease_until = NULL,
                    retry_count = ?,
                    next_retry_at = CASE WHEN ? THEN
                        clock_timestamp() + (? * INTERVAL '1 second')
                        ELSE NULL END,
                    last_error = ?,
                    updated_at = clock_timestamp()
                WHERE id = ? AND processing_attempt_id = ?
                  AND status = 'PROCESSING' AND lease_until <= clock_timestamp()
                """, retry ? "UPLOADED" : "FAILED",
                retry ? Math.incrementExact(count) : count, retry, delay,
                retry ? "Processing lease expired" : "Processing lease expired; retries exhausted",
                candidate.videoId(), candidate.attemptId()) == 1;
    }
}
