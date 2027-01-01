package com.StreamForge.StreamForge.integration;

import com.StreamForge.StreamForge.controller.VideoController;
import com.StreamForge.StreamForge.exception.GlobalExceptionHandler;
import com.StreamForge.StreamForge.metadata.VideoMetadata;
import com.StreamForge.StreamForge.processing.VideoProcessingStateService;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.*;

import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;

import static org.junit.jupiter.api.Assertions.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

@SpringBootTest(properties = {
        "app.processing.auto-enabled=false",
        "app.processing.lease-duration-seconds=300"
})
class VideoProcessingClaimIntegrationTests {

    @Autowired
    private VideoProcessingStateService stateService;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    @Autowired
    private PlatformTransactionManager transactionManager;

    @Autowired
    private VideoController videoController;

    @Value("${app.storage.location}")
    private String storageLocation;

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
                "Atomic Claim Test",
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
                                "Expected successful video claim"
                        )
                );
    }

    private void assertProcessingAttempt(UUID attemptId) {

        Map<String, Object> row = jdbcTemplate.queryForMap("""
                SELECT status, processing_attempt_id, lease_until
                FROM videos
                WHERE id = ?
                """,
                videoId
        );

        assertEquals("PROCESSING", row.get("status"));

        assertEquals(
                attemptId,
                row.get("processing_attempt_id")
        );

        assertNotNull(row.get("lease_until"));
    }

    private void assertLeaseReleased() {

        Map<String, Object> row = jdbcTemplate.queryForMap("""
                SELECT processing_attempt_id,
                       lease_until,
                       next_retry_at
                FROM videos
                WHERE id = ?
                """,
                videoId
        );

        assertNull(row.get("processing_attempt_id"));
        assertNull(row.get("lease_until"));
        assertNull(row.get("next_retry_at"));
    }

    @Test
    void shouldAllowOnlyOneConcurrentWorkerToClaimVideo()
            throws Exception {

        ExecutorService executor =
                Executors.newFixedThreadPool(2);

        CountDownLatch readyLatch =
                new CountDownLatch(2);

        CountDownLatch startLatch =
                new CountDownLatch(1);

        try {

            Callable<Optional<UUID>> worker = () -> {

                readyLatch.countDown();

                startLatch.await();

                return stateService.claimVideo(videoId);
            };

            Future<Optional<UUID>> workerA =
                    executor.submit(worker);

            Future<Optional<UUID>> workerB =
                    executor.submit(worker);

            assertTrue(
                    readyLatch.await(10, TimeUnit.SECONDS)
            );

            startLatch.countDown();

            Optional<UUID> resultA =
                    workerA.get(15, TimeUnit.SECONDS);

            Optional<UUID> resultB =
                    workerB.get(15, TimeUnit.SECONDS);

            assertNotEquals(
                    resultA.isPresent(),
                    resultB.isPresent()
            );

            UUID winner = resultA
                    .or(() -> resultB)
                    .orElseThrow();

            assertProcessingAttempt(winner);

            assertTrue(
                    stateService.claimVideo(videoId).isEmpty()
            );

        } finally {

            startLatch.countDown();

            executor.shutdownNow();

            executor.awaitTermination(
                    10,
                    TimeUnit.SECONDS
            );
        }
    }

    @Test
    void shouldPersistMetadataAndMarkVideoReady() {

        UUID attemptId = claim();

        VideoMetadata metadata = new VideoMetadata(
                15600L,
                450,
                408,
                "h264"
        );

        stateService.completeVideo(
                videoId,
                attemptId,
                videoId + "/index.m3u8",
                metadata
        );

        Map<String, Object> row = jdbcTemplate.queryForMap("""
                SELECT status, duration, width, height,
                       video_codec, hls_playlist_key
                FROM videos
                WHERE id = ?
                """,
                videoId
        );

        assertEquals("READY", row.get("status"));
        assertEquals(15600L, row.get("duration"));
        assertEquals(450, row.get("width"));
        assertEquals(408, row.get("height"));
        assertEquals("h264", row.get("video_codec"));

        assertEquals(
                videoId + "/" + attemptId + "/index.m3u8",
                row.get("hls_playlist_key")
        );
        assertLeaseReleased();

        assertFalse(
                stateService.failVideoIfProcessing(
                        videoId,
                        attemptId
                )
        );

        assertEquals(
                "READY",
                jdbcTemplate.queryForObject(
                        "SELECT status FROM videos WHERE id = ?",
                        String.class,
                        videoId
                )
        );
    }

    @Test
    void shouldMarkProcessingVideoAsFailed() {

        UUID attemptId = claim();

        assertTrue(
                stateService.failVideoIfProcessing(
                        videoId,
                        attemptId
                )
        );

        String status = jdbcTemplate.queryForObject(
                "SELECT status FROM videos WHERE id = ?",
                String.class,
                videoId
        );

        assertEquals("FAILED", status);

        assertLeaseReleased();

        assertFalse(
                stateService.failVideoIfProcessing(
                        videoId,
                        attemptId
                )
        );
    }

    @Test
    void shouldRejectCompletionWithoutClaimingVideo() {

        UUID attemptId = UUID.randomUUID();

        VideoMetadata metadata = new VideoMetadata(
                3000L, 320, 240, "h264"
        );

        assertThrows(
                IllegalStateException.class,
                () -> stateService.completeVideo(
                        videoId,
                        attemptId,
                        videoId + "/index.m3u8",
                        metadata
                )
        );

        assertEquals(
                "UPLOADED",
                jdbcTemplate.queryForObject(
                        "SELECT status FROM videos WHERE id = ?",
                        String.class,
                        videoId
                )
        );
    }

    @Test
    void shouldRejectInvalidMetadata() {

        UUID attemptId = claim();

        VideoMetadata metadata = new VideoMetadata(
                -3000L, 320, 240, "h264"
        );

        assertThrows(
                IllegalArgumentException.class,
                () -> stateService.completeVideo(
                        videoId,
                        attemptId,
                        videoId + "/index.m3u8",
                        metadata
                )
        );

        Map<String, Object> row = jdbcTemplate.queryForMap("""
                SELECT status, duration, width, height,
                       video_codec, hls_playlist_key
                FROM videos
                WHERE id = ?
                """,
                videoId
        );

        assertEquals("PROCESSING", row.get("status"));
        assertNull(row.get("duration"));
        assertNull(row.get("width"));
        assertNull(row.get("height"));
        assertNull(row.get("video_codec"));
        assertNull(row.get("hls_playlist_key"));

        assertProcessingAttempt(attemptId);
    }

    @Test
    void shouldRollbackVideoCompletion() {

        UUID attemptId = claim();

        TransactionTemplate transactionTemplate =
                new TransactionTemplate(transactionManager);

        VideoMetadata metadata = new VideoMetadata(
                3000L, 320, 240, "h264"
        );

        IllegalStateException failure = assertThrows(
                IllegalStateException.class,
                () -> transactionTemplate.executeWithoutResult(
                        transaction -> {

                            stateService.completeVideo(
                                    videoId,
                                    attemptId,
                                    videoId + "/index.m3u8",
                                    metadata
                            );

                            throw new IllegalStateException(
                                    "Simulated transaction failure"
                            );
                        }
                )
        );

        assertEquals(
                "Simulated transaction failure",
                failure.getMessage()
        );

        Map<String, Object> row = jdbcTemplate.queryForMap("""
                SELECT status, duration, width, height,
                       video_codec, hls_playlist_key
                FROM videos
                WHERE id = ?
                """,
                videoId
        );

        assertEquals("PROCESSING", row.get("status"));
        assertNull(row.get("duration"));
        assertNull(row.get("width"));
        assertNull(row.get("height"));
        assertNull(row.get("video_codec"));
        assertNull(row.get("hls_playlist_key"));

        assertProcessingAttempt(attemptId);
    }

    @Test
    void shouldReturn409WhenDeletingProcessingVideo()
            throws Exception {

        Path storageRoot = Path.of(storageLocation)
                .toAbsolutePath()
                .normalize();

        Files.createDirectories(storageRoot);

        Path originalFile = storageRoot.resolve(
                videoId + ".mp4"
        );

        Files.write(
                originalFile,
                new byte[]{1, 2, 3, 4},
                StandardOpenOption.CREATE_NEW,
                StandardOpenOption.WRITE
        );

        try {

            UUID attemptId = claim();

            MockMvc mockMvc = MockMvcBuilders
                    .standaloneSetup(videoController)
                    .setControllerAdvice(
                            new GlobalExceptionHandler()
                    )
                    .build();

            mockMvc.perform(
                            delete("/api/videos/{id}", videoId)
                    )
                    .andExpect(status().isConflict())
                    .andExpect(jsonPath("$.status").value(409))
                    .andExpect(jsonPath("$.title")
                            .value("Video Processing Conflict"));

            assertProcessingAttempt(attemptId);

            assertTrue(Files.exists(originalFile));

        } finally {

            Files.deleteIfExists(originalFile);
        }
    }

    @Test
    void shouldRejectWrongAttemptWhileLeaseIsActive() {

        UUID actualAttemptId = claim();

        UUID wrongAttemptId = UUID.randomUUID();

        VideoMetadata metadata = new VideoMetadata(
                3000L, 320, 240, "h264"
        );

        assertThrows(
                IllegalStateException.class,
                () -> stateService.completeVideo(
                        videoId,
                        wrongAttemptId,
                        videoId + "/index.m3u8",
                        metadata
                )
        );

        assertFalse(
                stateService.failVideoIfProcessing(
                        videoId,
                        wrongAttemptId
                )
        );

        assertProcessingAttempt(actualAttemptId);
    }

    @Test
    void shouldRejectExpiredOwnerWithoutWaiting() {

        UUID attemptId = claim();

        jdbcTemplate.update("""
                UPDATE videos
                SET lease_until =
                    CURRENT_TIMESTAMP - INTERVAL '1 day'
                WHERE id = ?
                """,
                videoId
        );

        VideoMetadata metadata = new VideoMetadata(
                3000L, 320, 240, "h264"
        );

        assertThrows(
                IllegalStateException.class,
                () -> stateService.completeVideo(
                        videoId,
                        attemptId,
                        videoId + "/index.m3u8",
                        metadata
                )
        );

        assertFalse(
                stateService.failVideoIfProcessing(
                        videoId,
                        attemptId
                )
        );

        assertProcessingAttempt(attemptId);
    }

    @Test
    void shouldRejectStaleWorkerAfterOwnershipChanges() {

        UUID oldAttemptId = claim();

        // Simulate recovery requeuing an abandoned video

        jdbcTemplate.update("""
                UPDATE videos
                SET status = 'UPLOADED',
                    processing_attempt_id = NULL,
                    lease_until = NULL
                WHERE id = ?
                """,
                videoId
        );

        UUID newAttemptId = claim();

        assertNotEquals(oldAttemptId, newAttemptId);

        VideoMetadata metadata = new VideoMetadata(
                3000L, 320, 240, "h264"
        );

        assertThrows(
                IllegalStateException.class,
                () -> stateService.completeVideo(
                        videoId,
                        oldAttemptId,
                        videoId + "/index.m3u8",
                        metadata
                )
        );

        assertFalse(
                stateService.failVideoIfProcessing(
                        videoId,
                        oldAttemptId
                )
        );

        assertProcessingAttempt(newAttemptId);

        stateService.completeVideo(
                videoId,
                newAttemptId,
                videoId + "/index.m3u8",
                metadata
        );

        assertEquals(
                "READY",
                jdbcTemplate.queryForObject(
                        "SELECT status FROM videos WHERE id = ?",
                        String.class,
                        videoId
                )
        );

        assertLeaseReleased();
    }

    @Test
    void shouldBlockEarlyRetryAndClearDueRetryTimeOnClaim() {

        jdbcTemplate.update("""
                UPDATE videos
                SET next_retry_at =
                    CURRENT_TIMESTAMP + INTERVAL '1 day',
                    retry_count = 1
                WHERE id = ?
                """,
                videoId
        );

        assertTrue(
                stateService.claimVideo(videoId).isEmpty()
        );

        assertEquals(
                "UPLOADED",
                jdbcTemplate.queryForObject(
                        "SELECT status FROM videos WHERE id = ?",
                        String.class,
                        videoId
                )
        );

        jdbcTemplate.update("""
                UPDATE videos
                SET next_retry_at =
                    CURRENT_TIMESTAMP - INTERVAL '1 day'
                WHERE id = ?
                """,
                videoId
        );

        UUID attemptId = claim();

        assertProcessingAttempt(attemptId);

        Map<String, Object> row = jdbcTemplate.queryForMap("""
                SELECT next_retry_at, retry_count
                FROM videos
                WHERE id = ?
                """,
                videoId
        );

        assertNull(row.get("next_retry_at"));
        assertEquals(1, row.get("retry_count"));
    }
}