package com.StreamForge.StreamForge.integration;

import com.StreamForge.StreamForge.metadata.VideoMetadata;
import com.StreamForge.StreamForge.processing.VideoProcessingStateService;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.JdbcTemplate;

import java.util.Map;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;

@SpringBootTest(properties = {
        "app.processing.auto-enabled=false",
        "app.processing.cleanup-enabled=false"
})
class ThumbnailPublicationIntegrationTests {

    @Autowired
    private JdbcTemplate jdbc;

    @Autowired
    private VideoProcessingStateService stateService;

    private UUID videoId;

    private static final VideoMetadata METADATA =
            new VideoMetadata(
                    15000L,
                    1920,
                    1080,
                    "h264"
            );

    @BeforeEach
    void setUp() {

        videoId = UUID.randomUUID();

        jdbc.update("""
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
                VALUES (
                    ?,
                    'Thumbnail integration test',
                    'test.mp4',
                    ?,
                    100,
                    'video/mp4',
                    'UPLOADED',
                    CURRENT_TIMESTAMP,
                    CURRENT_TIMESTAMP
                )
                """,
                videoId,
                videoId + ".mp4"
        );
    }

    @AfterEach
    void cleanUp() {

        jdbc.update(
                "DELETE FROM videos WHERE id = ?",
                videoId
        );
    }

    private Map<String, Object> loadVideo() {

        return jdbc.queryForMap("""
                SELECT status,
                       hls_playlist_key,
                       thumbnail_key,
                       processing_attempt_id,
                       lease_until
                FROM videos
                WHERE id = ?
                """, videoId);
    }

    // 1. Publish HLS and thumbnail together

    @Test
    void shouldPublishThumbnailWithReadyVideo() {

        UUID attemptId = stateService
                .claimVideo(videoId)
                .orElseThrow();

        stateService.completeVideo(
                videoId,
                attemptId,
                videoId + "/index.m3u8",
                METADATA,
                true
        );

        Map<String, Object> video = loadVideo();

        String prefix = videoId + "/" + attemptId;

        assertEquals(
                "READY",
                video.get("status").toString()
        );

        assertEquals(
                prefix + "/index.m3u8",
                video.get("hls_playlist_key")
        );

        assertEquals(
                prefix + "/thumbnail.jpg",
                video.get("thumbnail_key")
        );

        assertNull(video.get("processing_attempt_id"));
        assertNull(video.get("lease_until"));
    }

    // 2. Thumbnail failure must not prevent playback

    @Test
    void shouldPublishReadyVideoWithoutThumbnail() {

        UUID attemptId = stateService
                .claimVideo(videoId)
                .orElseThrow();

        stateService.completeVideo(
                videoId,
                attemptId,
                videoId + "/index.m3u8",
                METADATA,
                false
        );

        Map<String, Object> video = loadVideo();

        assertEquals(
                "READY",
                video.get("status").toString()
        );

        assertNotNull(video.get("hls_playlist_key"));

        assertNull(video.get("thumbnail_key"));

        assertNull(video.get("processing_attempt_id"));
        assertNull(video.get("lease_until"));
    }

    // 3. Reject a worker with the wrong attempt ID

    @Test
    void shouldRejectThumbnailPublicationByWrongAttempt() {

        UUID actualAttempt = stateService
                .claimVideo(videoId)
                .orElseThrow();

        UUID wrongAttempt = UUID.randomUUID();

        assertThrows(
                IllegalStateException.class,
                () -> stateService.completeVideo(
                        videoId,
                        wrongAttempt,
                        videoId + "/index.m3u8",
                        METADATA,
                        true
                )
        );

        Map<String, Object> video = loadVideo();

        assertEquals(
                "PROCESSING",
                video.get("status").toString()
        );

        assertEquals(
                actualAttempt,
                video.get("processing_attempt_id")
        );

        assertNull(video.get("hls_playlist_key"));
        assertNull(video.get("thumbnail_key"));
    }

    // 4. Reject thumbnail publication after lease expiration

    @Test
    void shouldRejectThumbnailPublicationAfterLeaseExpires() {

        UUID attemptId = stateService
                .claimVideo(videoId)
                .orElseThrow();

        jdbc.update("""
                UPDATE videos
                SET lease_until =
                    CURRENT_TIMESTAMP - INTERVAL '1 second'
                WHERE id = ?
                """, videoId);

        assertThrows(
                IllegalStateException.class,
                () -> stateService.completeVideo(
                        videoId,
                        attemptId,
                        videoId + "/index.m3u8",
                        METADATA,
                        true
                )
        );

        Map<String, Object> video = loadVideo();

        assertEquals(
                "PROCESSING",
                video.get("status").toString()
        );

        assertNull(video.get("hls_playlist_key"));
        assertNull(video.get("thumbnail_key"));
    }

    // 5. Verify database thumbnail constraint

    @Test
    void shouldRejectThumbnailFromDifferentAttemptInDatabase() {

        UUID attemptId = stateService
                .claimVideo(videoId)
                .orElseThrow();

        stateService.completeVideo(
                videoId,
                attemptId,
                videoId + "/index.m3u8",
                METADATA,
                true
        );

        UUID wrongAttempt = UUID.randomUUID();

        String invalidThumbnailKey =
                videoId + "/" + wrongAttempt
                        + "/thumbnail.jpg";

        assertThrows(
                DataIntegrityViolationException.class,
                () -> jdbc.update("""
                        UPDATE videos
                        SET thumbnail_key = ?
                        WHERE id = ?
                        """,
                        invalidThumbnailKey,
                        videoId
                )
        );

        Map<String, Object> video = loadVideo();

        assertEquals(
                videoId + "/" + attemptId + "/thumbnail.jpg",
                video.get("thumbnail_key")
        );
    }
}