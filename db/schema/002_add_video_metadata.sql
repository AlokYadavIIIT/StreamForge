BEGIN;

ALTER TABLE videos
    ADD COLUMN width INTEGER,
    ADD COLUMN height INTEGER,
    ADD COLUMN video_codec VARCHAR(100);

ALTER TABLE videos
    ADD CONSTRAINT videos_width_check
        CHECK (width > 0),

    ADD CONSTRAINT videos_height_check
        CHECK (height > 0),

    ADD CONSTRAINT videos_video_codec_check
        CHECK (length(btrim(video_codec)) > 0);

COMMIT;