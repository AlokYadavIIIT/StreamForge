BEGIN;

ALTER TABLE videos
    ADD COLUMN thumbnail_key VARCHAR(255);

ALTER TABLE videos
    ADD CONSTRAINT videos_thumbnail_key_check
        CHECK (
            thumbnail_key IS NULL
                OR (
                status = 'READY'
                    AND hls_playlist_key IS NOT NULL
                    AND hls_playlist_key LIKE '%/index.m3u8'
                    AND thumbnail_key = (
                    LEFT(
                    hls_playlist_key,
                    LENGTH(hls_playlist_key)
                    - LENGTH('/index.m3u8')
                    ) || '/thumbnail.jpg'
                    )
                )
            );

COMMIT;