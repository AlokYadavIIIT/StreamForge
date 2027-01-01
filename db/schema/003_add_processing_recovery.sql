BEGIN;

ALTER TABLE videos
    ADD COLUMN processing_attempt_id UUID,
    ADD COLUMN lease_until TIMESTAMPTZ,
    ADD COLUMN retry_count INTEGER NOT NULL DEFAULT 0,
    ADD COLUMN next_retry_at TIMESTAMPTZ,
    ADD COLUMN last_error TEXT;

ALTER TABLE videos
    ADD CONSTRAINT videos_retry_count_check
        CHECK (retry_count >= 0),

    ADD CONSTRAINT videos_processing_lease_check
        CHECK (
            (processing_attempt_id IS NULL AND lease_until IS NULL)
            OR
            (processing_attempt_id IS NOT NULL AND lease_until IS NOT NULL)
        );

CREATE INDEX idx_videos_expired_leases
    ON videos (lease_until)
    WHERE status = 'PROCESSING';

CREATE INDEX idx_videos_pending_retries
    ON videos (next_retry_at)
    WHERE status = 'UPLOADED';

COMMIT;
