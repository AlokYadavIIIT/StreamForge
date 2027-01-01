package com.StreamForge.StreamForge.integration;

import com.StreamForge.StreamForge.processing.VideoProcessingStateService;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.AfterEach;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;

import java.util.UUID;
import java.util.concurrent.*;

import static org.junit.jupiter.api.Assertions.*;

import com.StreamForge.StreamForge.metadata.VideoMetadata;

import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import java.util.Map;

import com.StreamForge.StreamForge.controller.VideoController;
import com.StreamForge.StreamForge.exception.GlobalExceptionHandler;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

@SpringBootTest
class VideoProcessingClaimIntegrationTests {

    @Autowired
    private VideoProcessingStateService stateService;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    @Autowired
    private PlatformTransactionManager transactionManager;

    private UUID videoId;

    @Autowired
    private VideoController videoController;

    @Value("${app.storage.location}")
    private String storageLocation;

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

            Callable<Boolean> worker = () -> {

                readyLatch.countDown();

                startLatch.await();

                return stateService.claimVideo(videoId);
            };

            Future<Boolean> workerA =
                    executor.submit(worker);

            Future<Boolean> workerB =
                    executor.submit(worker);

            assertTrue(
                    readyLatch.await(10, TimeUnit.SECONDS)
            );

            startLatch.countDown();

            boolean resultA =
                    workerA.get(15, TimeUnit.SECONDS);

            boolean resultB =
                    workerB.get(15, TimeUnit.SECONDS);

            // Exactly one worker must succeed

            assertNotEquals(resultA, resultB);

            // Verify final database status

            String status = jdbcTemplate.queryForObject(
                    "SELECT status FROM videos WHERE id = ?",
                    String.class,
                    videoId
            );

            assertEquals("PROCESSING", status);

            // Another claim must be rejected

            assertFalse(stateService.claimVideo(videoId));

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

        assertTrue(stateService.claimVideo(videoId));

        VideoMetadata metadata = new VideoMetadata(
                15600L,
                450,
                408,
                "h264"
        );

        stateService.completeVideo(
                videoId,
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
                videoId + "/index.m3u8",
                row.get("hls_playlist_key")
        );

        // A completed video must not become FAILED

        assertFalse(
                stateService.failVideoIfProcessing(videoId)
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

        assertTrue(stateService.claimVideo(videoId));

        assertTrue(
                stateService.failVideoIfProcessing(videoId)
        );

        String status = jdbcTemplate.queryForObject(
                "SELECT status FROM videos WHERE id = ?",
                String.class,
                videoId
        );

        assertEquals("FAILED", status);

        assertFalse(
                stateService.failVideoIfProcessing(videoId)
        );
    }

    @Test
    void shouldRejectCompletionWithoutClaimingVideo() {

        VideoMetadata metadata = new VideoMetadata(
                3000L, 320, 240, "h264"
        );

        assertThrows(
                IllegalStateException.class,
                () -> stateService.completeVideo(
                        videoId,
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

        assertTrue(stateService.claimVideo(videoId));

        VideoMetadata metadata = new VideoMetadata(
                -3000L, 320, 240, "h264"
        );

        assertThrows(
                IllegalArgumentException.class,
                () -> stateService.completeVideo(
                        videoId,
                        videoId + "/index.m3u8",
                        metadata
                )
        );

        Map<String, Object> row = jdbcTemplate.queryForMap("""
            SELECT status, duration, width, height,
                   video_codec, hls_playlist_key
            FROM videos WHERE id = ?
            """,
                videoId
        );

        assertEquals("PROCESSING", row.get("status"));
        assertNull(row.get("duration"));
        assertNull(row.get("width"));
        assertNull(row.get("height"));
        assertNull(row.get("video_codec"));
        assertNull(row.get("hls_playlist_key"));
    }

    @Test
    void shouldRollbackVideoCompletion() {

        assertTrue(stateService.claimVideo(videoId));

        TransactionTemplate transactionTemplate =
                new TransactionTemplate(transactionManager);

        VideoMetadata metadata = new VideoMetadata(
                3000L, 320, 240, "h264"
        );

        assertThrows(
                IllegalStateException.class,
                () -> transactionTemplate.executeWithoutResult(
                        transaction -> {

                            stateService.completeVideo(
                                    videoId,
                                    videoId + "/index.m3u8",
                                    metadata
                            );

                            throw new IllegalStateException(
                                    "Simulated transaction failure"
                            );
                        }
                )
        );

        Map<String, Object> row = jdbcTemplate.queryForMap("""
            SELECT status, duration, width, height,
                   video_codec, hls_playlist_key
            FROM videos WHERE id = ?
            """,
                videoId
        );

        assertEquals("PROCESSING", row.get("status"));
        assertNull(row.get("duration"));
        assertNull(row.get("width"));
        assertNull(row.get("height"));
        assertNull(row.get("video_codec"));
        assertNull(row.get("hls_playlist_key"));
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

            assertTrue(stateService.claimVideo(videoId));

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

            String status = jdbcTemplate.queryForObject(
                    "SELECT status FROM videos WHERE id = ?",
                    String.class,
                    videoId
            );

            assertEquals("PROCESSING", status);

            assertTrue(Files.exists(originalFile));

        } finally {

            Files.deleteIfExists(originalFile);
        }
    }

}