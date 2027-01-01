package com.StreamForge.StreamForge.processing;

import org.junit.jupiter.api.*;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import java.nio.file.*;
import java.nio.file.attribute.FileTime;
import java.time.Instant;
import java.time.Duration;
import java.util.UUID;
import java.util.concurrent.*;

import static org.junit.jupiter.api.Assertions.*;

@SpringBootTest(properties = {"app.processing.auto-enabled=false", "app.processing.cleanup-enabled=false"})
class VideoAttemptCleanupIntegrationTests {
    @Autowired JdbcTemplate jdbc;
    @Autowired PlatformTransactionManager manager;
    @TempDir Path root;
    private final UUID video = UUID.randomUUID();
    private final UUID attempt = UUID.randomUUID();
    private final UUID winner = UUID.randomUUID();
    private final FileTime old = FileTime.from(Instant.now().minus(Duration.ofDays(3)));
    private VideoAttemptCleanup cleanup;
    private Path dir;

    private Path output(UUID id) throws Exception {
        Path folder = Files.createDirectories(root.resolve(video.toString()).resolve(id.toString()));
        for (String name : new String[]{"index.m3u8", "segment_000.ts", "ffmpeg.log"}) {
            Files.setLastModifiedTime(Files.writeString(folder.resolve(name), "test"), old);
        }
        return Files.setLastModifiedTime(folder, old);
    }

    @BeforeEach
    void prepare() throws Exception {
        root = root.toRealPath();
        cleanup = new VideoAttemptCleanup(jdbc, manager, root.toString(), 24, false);
        dir = output(attempt);
        jdbc.update("""
                INSERT INTO videos (id,title,original_filename,storage_key,file_size,
                    content_type,status,hls_playlist_key,created_at,updated_at)
                VALUES (?, 'cleanup test', 'test.mp4', ?, 100, 'video/mp4', 'READY', ?,
                        CURRENT_TIMESTAMP - INTERVAL '4 days', CURRENT_TIMESTAMP - INTERVAL '3 days')
                """, video, video + ".mp4", video + "/" + winner + "/index.m3u8");
    }

    @AfterEach
    void removeFixture() {
        jdbc.update("DELETE FROM videos WHERE id = ?", video);
    }

    @Test
    void deletesOnlyUnpublishedAttemptAndKeepsFlatFiles() throws Exception {
        Path published = output(winner);
        Path legacy = Files.writeString(dir.getParent().resolve("index.m3u8"), "legacy");
        cleanup.scan();
        cleanup.scan();
        assertTrue(Files.notExists(dir));
        assertEquals("test", Files.readString(published.resolve("segment_000.ts")));
        assertEquals("legacy", Files.readString(legacy));
    }

    @Test
    void dryRunReportsCandidateWithoutDeletion() throws Exception {
        var preview = new VideoAttemptCleanup(jdbc, manager, root.toString(), 24, true);
        assertTrue(preview.inspect(video, attempt));
        assertTrue(Files.exists(dir.resolve("index.m3u8")));
    }

    @Test
    void preservesProcessingEvenWithExpiredLease() throws Exception {
        jdbc.update("""
                UPDATE videos SET status='PROCESSING', processing_attempt_id=?,
                  lease_until=CURRENT_TIMESTAMP - INTERVAL '1 day', hls_playlist_key=NULL WHERE id=?
                """, attempt, video);
        assertFalse(cleanup.inspect(video, attempt));
        assertTrue(Files.exists(dir));
    }

    @Test
    void skipsRecentFileAndRecentDatabaseTransition() throws Exception {
        Path file = dir.resolve("ffmpeg.log");
        Files.setLastModifiedTime(file, FileTime.from(Instant.now()));
        assertFalse(cleanup.inspect(video, attempt));
        Files.setLastModifiedTime(file, old);
        jdbc.update("UPDATE videos SET updated_at=CURRENT_TIMESTAMP WHERE id=?", video);
        assertFalse(cleanup.inspect(video, attempt));
        assertTrue(Files.exists(file));
    }

    @Test
    void skipsUnknownFilesAndNestedFolders() throws Exception {
        Path extra = Files.writeString(dir.resolve("unrelated.txt"), "keep");
        Files.setLastModifiedTime(extra, old);
        Files.setLastModifiedTime(dir, old);
        assertFalse(cleanup.inspect(video, attempt));
        Files.delete(extra);
        Files.createDirectory(dir.resolve("segment_001.ts"));
        Files.setLastModifiedTime(dir, old);
        assertFalse(cleanup.inspect(video, attempt));
        assertTrue(Files.exists(dir.resolve("index.m3u8")));
    }

    @Test
    void leavesMissingRowsAndMalformedKeysUntouched() throws Exception {
        jdbc.update("UPDATE videos SET hls_playlist_key='bad-key' WHERE id=?", video);
        assertFalse(cleanup.inspect(video, attempt));
        removeFixture();
        assertFalse(cleanup.inspect(video, attempt));
        assertTrue(Files.exists(dir));
    }

    @Test
    void skipsLockedRowAndRechecksPublicationAfterCommit() throws Exception {
        ExecutorService executor = Executors.newSingleThreadExecutor();
        try {
            new TransactionTemplate(manager).executeWithoutResult(status -> {
                jdbc.update("UPDATE videos SET hls_playlist_key=? WHERE id=?",
                        video + "/" + attempt + "/index.m3u8", video);
                Future<Boolean> result = executor.submit(() -> cleanup.inspect(video, attempt));
                boolean deleted = assertDoesNotThrow(() -> result.get(5, TimeUnit.SECONDS));
                assertFalse(deleted);
            });
            assertFalse(cleanup.inspect(video, attempt));
            assertTrue(Files.exists(dir.resolve("index.m3u8")));
        } finally {
            executor.shutdownNow();
        }
    }
}
