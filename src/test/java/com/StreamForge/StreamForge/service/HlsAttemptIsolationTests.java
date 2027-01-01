package com.StreamForge.StreamForge.service;

import com.StreamForge.StreamForge.entity.Video;
import com.StreamForge.StreamForge.enums.VideoStatus;
import com.StreamForge.StreamForge.exception.HlsFileNotFoundException;
import com.StreamForge.StreamForge.exception.InvalidVideoRequestException;
import com.StreamForge.StreamForge.repository.VideoRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Optional;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class HlsAttemptIsolationTests {
    @TempDir Path root;
    private final UUID id = UUID.randomUUID();
    private final UUID winner = UUID.randomUUID();
    private final Video video = mock(Video.class);
    private HlsService hls;
    private Path base;

    @BeforeEach
    void setUp() throws Exception {
        VideoRepository repository = mock(VideoRepository.class);
        when(repository.findById(id)).thenReturn(Optional.of(video));
        when(video.getStatus()).thenReturn(VideoStatus.READY);
        when(video.getHlsPlaylistKey()).thenReturn(id + "/" + winner + "/index.m3u8");
        hls = new HlsService(root.toString(), repository);
        base = Files.createDirectory(root.resolve(id.toString()));
    }

    @Test
    void servesOnlyTheCommittedAttemptEvenIfAnotherWorkerWritesLater() throws Exception {
        Path good = Files.createDirectory(base.resolve(winner.toString()));
        Path stale = Files.createDirectory(base.resolve(UUID.randomUUID().toString()));
        for (String name : new String[]{"index.m3u8", "segment_000.ts"}) {
            Files.writeString(good.resolve(name), "winner");
            Files.writeString(stale.resolve(name), "late");
            Files.writeString(base.resolve(name), "legacy");
        }
        assertEquals("winner", Files.readString(hls.loadPlaylist(id).getFile().toPath()));
        assertEquals("winner", Files.readString(hls.loadSegment(id, "segment_000.ts").getFile().toPath()));
    }

    @Test
    void neverFallsBackToLegacyFilesWhenPublishedAttemptIsMissing() throws Exception {
        Files.writeString(base.resolve("index.m3u8"), "old");
        assertThrows(HlsFileNotFoundException.class, () -> hls.loadPlaylist(id));
    }

    @Test
    void keepsLegacyPlaylistsReadable() throws Exception {
        Files.writeString(base.resolve("index.m3u8"), "legacy");
        when(video.getHlsPlaylistKey()).thenReturn(id + "/index.m3u8", (String) null);
        for (int i = 0; i < 2; i++) {
            assertEquals("legacy", Files.readString(hls.loadPlaylist(id).getFile().toPath()));
        }
    }

    @Test
    void rejectsCrossVideoAndTraversalKeys() {
        for (String key : new String[]{UUID.randomUUID() + "/" + winner + "/index.m3u8",
                id + "/../index.m3u8", id + "/" + "x".repeat(36) + "/index.m3u8"}) {
            when(video.getHlsPlaylistKey()).thenReturn(key);
            assertThrows(InvalidVideoRequestException.class, () -> hls.loadPlaylist(id));
        }
    }
}
