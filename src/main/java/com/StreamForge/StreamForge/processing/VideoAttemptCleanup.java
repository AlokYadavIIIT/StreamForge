package com.StreamForge.StreamForge.processing;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.*;
import java.time.Duration;
import java.time.Instant;
import java.util.UUID;

@Component
@ConditionalOnProperty(name = "app.processing.cleanup-enabled", havingValue = "true")
public class VideoAttemptCleanup {
    private static final Logger log = LoggerFactory.getLogger(VideoAttemptCleanup.class);
    private final JdbcTemplate jdbc;
    private final TransactionTemplate tx;
    private final Path root;
    private final AttemptFiles files;
    private final Duration retention;
    private final boolean dryRun;

    public VideoAttemptCleanup(JdbcTemplate jdbc, PlatformTransactionManager manager,
                               @Value("${app.hls.location}") String location,
                               @Value("${app.processing.cleanup-retention-hours:24}") int hours,
                               @Value("${app.processing.cleanup-dry-run:true}") boolean dryRun) {
        if (hours < 1 || location.isBlank()) throw new IllegalArgumentException("Invalid cleanup settings");
        this.jdbc = jdbc;
        this.tx = new TransactionTemplate(manager);
        this.root = Path.of(location).toAbsolutePath().normalize();
        if (root.getParent() == null) throw new IllegalArgumentException("Unsafe HLS root");
        this.files = new AttemptFiles(root);
        this.retention = Duration.ofHours(hours);
        this.dryRun = dryRun;
    }

    @Scheduled(fixedDelayString = "${app.processing.cleanup-delay-ms:3600000}",
            initialDelayString = "${app.processing.cleanup-delay-ms:3600000}")
    public void scan() throws IOException {
        if (!Files.exists(root, LinkOption.NOFOLLOW_LINKS) || !AttemptFiles.plainDirectory(root)) return;
        try (var videos = Files.newDirectoryStream(root)) {
            for (Path parent : videos) {
                if (Thread.currentThread().isInterrupted()) return;
                UUID video = AttemptFiles.id(parent);
                if (video == null) continue;
                try {
                    if (!AttemptFiles.plainDirectory(parent)) continue;
                    try (var attempts = Files.newDirectoryStream(parent)) {
                        for (Path dir : attempts) {
                            if (Thread.currentThread().isInterrupted()) return;
                            UUID attempt = AttemptFiles.id(dir);
                            if (attempt == null) continue;
                            try {
                                if (inspect(video, attempt)) {
                                    log.info("{} HLS attempt {}/{}", dryRun ? "Would remove" : "Removed",
                                            video, attempt);
                                }
                            } catch (IOException | RuntimeException ex) {
                                log.warn("Cannot clean attempt {}/{}", video, attempt, ex);
                            }
                        }
                    }
                } catch (IOException | DirectoryIteratorException ex) {
                    log.warn("Cannot inspect video {}", video, ex);
                }
            }
        }
    }

    boolean inspect(UUID video, UUID attempt) throws IOException {
        Instant cutoff = Instant.now().minus(retention);
        if (!files.eligible(video, attempt, cutoff)) return false;
        return Boolean.TRUE.equals(tx.execute(status -> {
            // No row, locked row, live job or recent transition means skip.
            var keys = jdbc.query("""
                    SELECT hls_playlist_key FROM videos
                    WHERE id = ? AND status IN ('READY', 'FAILED', 'UPLOADED')
                      AND processing_attempt_id IS NULL AND lease_until IS NULL
                      AND updated_at < clock_timestamp() - (? * INTERVAL '1 second')
                    FOR UPDATE SKIP LOCKED
                    """, (rs, i) -> rs.getString(1), video, retention.toSeconds());
            if (keys.size() != 1 || AttemptFiles.protectedKey(video, attempt, keys.getFirst())) {
                return false;
            }
            try {
                return dryRun || files.remove(video, attempt, cutoff);
            } catch (IOException ex) {
                throw new UncheckedIOException(ex);
            }
        }));
    }
}
