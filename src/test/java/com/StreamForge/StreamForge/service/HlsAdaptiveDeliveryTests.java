package com.StreamForge.StreamForge.service;

import com.StreamForge.StreamForge.entity.Video;
import com.StreamForge.StreamForge.enums.VideoStatus;
import com.StreamForge.StreamForge.repository.VideoRepository;

import com.StreamForge.StreamForge.exception.InvalidVideoRequestException;
import com.StreamForge.StreamForge.exception.HlsFileNotFoundException;
import com.StreamForge.StreamForge.exception.VideoNotFoundException;
import com.StreamForge.StreamForge.exception.VideoNotReadyException;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import org.springframework.core.io.Resource;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.charset.StandardCharsets;
import java.util.Optional;
import java.util.UUID;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;
import static org.junit.jupiter.api.Assumptions.*;
import static org.mockito.Mockito.*;

class HlsAdaptiveDeliveryTests {

    @TempDir
    Path tempDir;

    private UUID videoId;
    private UUID attemptId;

    private Path root;
    private Path attemptDirectory;

    private VideoRepository repository;
    private Video video;
    private HlsService service;

    @BeforeEach
    void setUp() throws IOException {

        videoId = UUID.randomUUID();
        attemptId = UUID.randomUUID();

        root = tempDir.resolve("processed");

        attemptDirectory = root
                .resolve(videoId.toString())
                .resolve(attemptId.toString());

        Files.createDirectories(
                attemptDirectory.resolve("360p")
        );

        Files.createDirectories(
                attemptDirectory.resolve("720p")
        );

        Files.writeString(
                attemptDirectory.resolve("index.m3u8"),
                "#EXTM3U\n"
                        + "#EXT-X-STREAM-INF:BANDWIDTH=900000\n"
                        + "360p/index.m3u8\n"
                        + "#EXT-X-STREAM-INF:BANDWIDTH=3000000\n"
                        + "720p/index.m3u8\n"
        );

        Files.writeString(
                attemptDirectory.resolve("360p/index.m3u8"),
                "#EXTM3U\n#EXTINF:6,\nsegment_000.ts\n"
                        + "#EXT-X-ENDLIST\n"
        );

        Files.writeString(
                attemptDirectory.resolve("360p/segment_000.ts"),
                "360p segment"
        );

        Files.writeString(
                attemptDirectory.resolve("720p/segment_000.ts"),
                "720p segment"
        );

        repository = mock(VideoRepository.class);
        video = mock(Video.class);

        when(video.getStatus())
                .thenReturn(VideoStatus.READY);

        when(video.getHlsPlaylistKey())
                .thenReturn(
                        videoId + "/" + attemptId + "/index.m3u8"
                );

        when(repository.findById(videoId))
                .thenReturn(Optional.of(video));

        service = new HlsService(
                root.toString(),
                repository
        );
    }

    private String read(Resource resource)
            throws IOException {

        try (var input = resource.getInputStream()) {

            return new String(
                    input.readAllBytes(),
                    StandardCharsets.UTF_8
            );
        }
    }

    @Test
    void shouldDeliverMasterPlaylist() throws IOException {

        String content = read(
                service.loadPlaylist(videoId)
        );

        assertTrue(content.contains("360p/index.m3u8"));
        assertTrue(content.contains("720p/index.m3u8"));
    }

    @Test
    void shouldDeliverRenditionPlaylist() throws IOException {

        String content = read(
                service.loadRenditionPlaylist(videoId, "360p")
        );

        assertTrue(content.contains("segment_000.ts"));
    }

    @Test
    void shouldDeliverCorrectResolutionSegment()
            throws IOException {

        assertEquals(
                "360p segment",
                read(service.loadRenditionSegment(
                        videoId, "360p", "segment_000.ts"
                ))
        );

        assertEquals(
                "720p segment",
                read(service.loadRenditionSegment(
                        videoId, "720p", "segment_000.ts"
                ))
        );
    }

    @Test
    void shouldRejectInvalidRenditions() {

        for (String quality : List.of(
                "9999p", "abc", "0p", "361p", "0360p"
        )) {

            assertThrows(
                    InvalidVideoRequestException.class,
                    () -> service.loadRenditionPlaylist(
                            videoId, quality
                    )
            );
        }
    }

    @Test
    void shouldRejectPathTraversal() {

        for (String quality : List.of(
                "..", "../720p", "360p/../720p",
                "..\\720p", "%2e%2e"
        )) {

            assertThrows(
                    InvalidVideoRequestException.class,
                    () -> service.loadRenditionSegment(
                            videoId,
                            quality,
                            "segment_000.ts"
                    )
            );
        }
    }

    @Test
    void shouldRejectInternalLogAccess() {

        assertThrows(
                InvalidVideoRequestException.class,
                () -> service.loadRenditionSegment(
                        videoId, "360p", "ffmpeg.log"
                )
        );
    }

    @Test
    void shouldRejectMissingRendition() {

        assertThrows(
                HlsFileNotFoundException.class,
                () -> service.loadRenditionPlaylist(
                        videoId, "1080p"
                )
        );
    }

    @Test
    void shouldRejectMissingSegment() {

        assertThrows(
                HlsFileNotFoundException.class,
                () -> service.loadRenditionSegment(
                        videoId, "360p", "segment_999.ts"
                )
        );
    }

    @Test
    void shouldRejectVideoNotReady() {

        when(video.getStatus())
                .thenReturn(VideoStatus.PROCESSING);

        assertThrows(
                VideoNotReadyException.class,
                () -> service.loadRenditionPlaylist(
                        videoId, "360p"
                )
        );
    }

    @Test
    void shouldRejectUnknownVideo() {

        UUID unknownId = UUID.randomUUID();

        when(repository.findById(unknownId))
                .thenReturn(Optional.empty());

        assertThrows(
                VideoNotFoundException.class,
                () -> service.loadRenditionPlaylist(
                        unknownId, "360p"
                )
        );
    }

    @Test
    void shouldServeOnlyPublishedAttempt()
            throws IOException {

        Path abandonedAttempt = root
                .resolve(videoId.toString())
                .resolve(UUID.randomUUID().toString());

        Files.createDirectories(
                abandonedAttempt.resolve("360p")
        );

        Files.writeString(
                abandonedAttempt.resolve("360p/segment_000.ts"),
                "Abandoned segment"
        );

        assertEquals(
                "360p segment",
                read(service.loadRenditionSegment(
                        videoId, "360p", "segment_000.ts"
                ))
        );

        Files.createDirectories(
                abandonedAttempt.resolve("1080p")
        );

        Files.writeString(
                abandonedAttempt.resolve("1080p/segment_000.ts"),
                "Unpublished segment"
        );

        assertThrows(
                HlsFileNotFoundException.class,
                () -> service.loadRenditionSegment(
                        videoId, "1080p", "segment_000.ts"
                )
        );
    }

    @Test
    void shouldPreserveLegacyVideoPlayback()
            throws IOException {

        Path legacyDirectory =
                root.resolve(videoId.toString());

        Files.writeString(
                legacyDirectory.resolve("index.m3u8"),
                "#EXTM3U\nsegment_000.ts\n"
        );

        Files.writeString(
                legacyDirectory.resolve("segment_000.ts"),
                "Legacy segment"
        );

        when(video.getHlsPlaylistKey())
                .thenReturn(videoId + "/index.m3u8");

        assertTrue(
                read(service.loadPlaylist(videoId))
                        .contains("segment_000.ts")
        );

        assertEquals(
                "Legacy segment",
                read(service.loadSegment(
                        videoId, "segment_000.ts"
                ))
        );
    }

    @Test
    void shouldRejectSymbolicLinkRendition()
            throws IOException {

        Path externalDirectory =
                tempDir.resolve("external");

        Files.createDirectories(externalDirectory);

        Files.writeString(
                externalDirectory.resolve("segment_000.ts"),
                "External content"
        );

        Path link = attemptDirectory.resolve("480p");

        try {

            Files.createSymbolicLink(link, externalDirectory);

        } catch (IOException
                 | UnsupportedOperationException
                 | SecurityException e) {

            assumeTrue(false,
                    "Symbolic links unavailable on this system");
        }

        assertThrows(
                InvalidVideoRequestException.class,
                () -> service.loadRenditionSegment(
                        videoId, "480p", "segment_000.ts"
                )
        );
    }
}