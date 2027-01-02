package com.StreamForge.StreamForge.thumbnail;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;

class ThumbnailStorageCleanupTests {

    @TempDir
    Path tempDir;

    private ThumbnailStorageCleanup thumbnailCleanup;

    private UUID videoId;
    private UUID attemptId;

    private String playlistKey;
    private String thumbnailKey;

    private Path attemptDirectory;

    @BeforeEach
    void setUp() throws Exception {

        thumbnailCleanup = new ThumbnailStorageCleanup(
                tempDir.toString()
        );

        videoId = UUID.randomUUID();
        attemptId = UUID.randomUUID();

        String prefix = videoId + "/" + attemptId;

        playlistKey = prefix + "/index.m3u8";
        thumbnailKey = prefix + "/thumbnail.jpg";

        attemptDirectory = tempDir.resolve(prefix);

        Files.createDirectories(attemptDirectory);
    }

    // 1. Successful thumbnail deletion

    @Test
    void shouldDeletePublishedThumbnail() throws Exception {

        Path thumbnail = attemptDirectory.resolve(
                "thumbnail.jpg"
        );

        Files.writeString(thumbnail, "thumbnail data");

        assertTrue(Files.exists(thumbnail));

        thumbnailCleanup.delete(
                videoId,
                playlistKey,
                thumbnailKey
        );

        assertFalse(Files.exists(thumbnail));

        assertTrue(Files.isDirectory(attemptDirectory));
    }

    // 2. Missing thumbnail

    @Test
    void shouldIgnoreMissingThumbnail() {

        assertDoesNotThrow(() ->
                thumbnailCleanup.delete(
                        videoId,
                        playlistKey,
                        thumbnailKey
                )
        );
    }

    // 3. Null thumbnail key

    @Test
    void shouldIgnoreNullThumbnailKey() {

        assertDoesNotThrow(() ->
                thumbnailCleanup.delete(
                        videoId,
                        playlistKey,
                        null
                )
        );
    }

    // 4. Legacy storage layout

    @Test
    void shouldDeleteLegacyThumbnail() throws Exception {

        Path videoDirectory = tempDir.resolve(
                videoId.toString()
        );

        Path thumbnail = videoDirectory.resolve(
                "thumbnail.jpg"
        );

        Files.writeString(thumbnail, "legacy thumbnail");

        thumbnailCleanup.delete(
                videoId,
                videoId + "/index.m3u8",
                videoId + "/thumbnail.jpg"
        );

        assertFalse(Files.exists(thumbnail));

        assertTrue(Files.isDirectory(videoDirectory));
    }

    // 5. Protect another processing attempt

    @Test
    void shouldRejectThumbnailFromDifferentAttempt()
            throws Exception {

        UUID otherAttempt = UUID.randomUUID();

        String otherPrefix = videoId + "/" + otherAttempt;

        Path otherDirectory = tempDir.resolve(otherPrefix);

        Files.createDirectories(otherDirectory);

        Path otherThumbnail = otherDirectory.resolve(
                "thumbnail.jpg"
        );

        Files.writeString(otherThumbnail, "other thumbnail");

        assertThrows(
                Exception.class,
                () -> thumbnailCleanup.delete(
                        videoId,
                        playlistKey,
                        otherPrefix + "/thumbnail.jpg"
                )
        );

        assertTrue(Files.exists(otherThumbnail));
    }

    // 6. Path traversal protection

    @Test
    void shouldRejectPathTraversal() throws Exception {

        Path protectedFile = tempDir.resolve("thumbnail.jpg");

        Files.writeString(protectedFile, "protected file");

        String invalidKey =
                videoId + "/" + attemptId
                        + "/../../thumbnail.jpg";

        assertThrows(
                Exception.class,
                () -> thumbnailCleanup.delete(
                        videoId,
                        playlistKey,
                        invalidKey
                )
        );

        assertTrue(Files.exists(protectedFile));
    }

    // 7. Preserve adaptive HLS files

    @Test
    void shouldPreserveHlsPlaylistsAndSegments()
            throws Exception {

        Path thumbnail = attemptDirectory.resolve(
                "thumbnail.jpg"
        );

        Path masterPlaylist = attemptDirectory.resolve(
                "index.m3u8"
        );

        Path renditionDirectory = attemptDirectory.resolve(
                "360p"
        );

        Files.createDirectories(renditionDirectory);

        Path renditionPlaylist = renditionDirectory.resolve(
                "index.m3u8"
        );

        Path segment = renditionDirectory.resolve(
                "segment_000.ts"
        );

        Files.writeString(thumbnail, "thumbnail");
        Files.writeString(masterPlaylist, "master playlist");
        Files.writeString(renditionPlaylist, "media playlist");
        Files.writeString(segment, "video segment");

        thumbnailCleanup.delete(
                videoId,
                playlistKey,
                thumbnailKey
        );

        assertFalse(Files.exists(thumbnail));

        assertTrue(Files.exists(masterPlaylist));
        assertTrue(Files.exists(renditionPlaylist));
        assertTrue(Files.exists(segment));
    }

    // 8. Protect another video's thumbnail

    @Test
    void shouldPreserveOtherVideoThumbnail()
            throws Exception {

        UUID otherVideoId = UUID.randomUUID();

        Path otherDirectory = tempDir.resolve(
                otherVideoId.toString()
        );

        Files.createDirectories(otherDirectory);

        Path otherThumbnail = otherDirectory.resolve(
                "thumbnail.jpg"
        );

        Path thumbnail = attemptDirectory.resolve(
                "thumbnail.jpg"
        );

        Files.writeString(otherThumbnail, "other video");
        Files.writeString(thumbnail, "current video");

        thumbnailCleanup.delete(
                videoId,
                playlistKey,
                thumbnailKey
        );

        assertFalse(Files.exists(thumbnail));
        assertTrue(Files.exists(otherThumbnail));
    }
}