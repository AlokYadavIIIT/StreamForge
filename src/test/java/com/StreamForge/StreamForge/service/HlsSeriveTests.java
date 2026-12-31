package com.StreamForge.StreamForge.service;

import com.StreamForge.StreamForge.entity.Video;
import com.StreamForge.StreamForge.enums.VideoStatus;
import com.StreamForge.StreamForge.repository.VideoRepository;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.core.io.Resource;

import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Optional;
import java.util.UUID;
import java.nio.charset.StandardCharsets;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

import com.StreamForge.StreamForge.exception.VideoNotFoundException;
import com.StreamForge.StreamForge.exception.VideoNotReadyException;
import com.StreamForge.StreamForge.exception.HlsFileNotFoundException;

import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;

import com.StreamForge.StreamForge.exception.InvalidVideoRequestException;

import org.junit.jupiter.params.provider.ValueSource;
import org.junit.jupiter.api.Assumptions;

import java.nio.file.FileSystemException;

class HlsServiceTests {

    @TempDir
    Path tempDir;

    private VideoRepository videoRepository;
    private HlsService hlsService;

    private UUID videoId;
    private Path processedRoot;

    @BeforeEach
    void setUp() throws IOException {

        videoRepository = mock(VideoRepository.class);

        processedRoot = tempDir.resolve("processed");

        hlsService = new HlsService(
                processedRoot.toString(),
                videoRepository
        );

        videoId = UUID.randomUUID();
    }

    private void mockReadyVideo() {

        Video video = mock(Video.class);

        when(video.getStatus())
                .thenReturn(VideoStatus.READY);

        when(videoRepository.findById(videoId))
                .thenReturn(Optional.of(video));
    }

    @Test
    void shouldLoadPlaylistForReadyVideo()
            throws IOException {

        mockReadyVideo();

        Path videoDirectory = Files.createDirectory(
                processedRoot.resolve(videoId.toString())
        );

        String playlistContent = """
                #EXTM3U
                #EXT-X-VERSION:3
                #EXT-X-TARGETDURATION:6
                #EXTINF:6.0,
                segment_000.ts
                #EXT-X-ENDLIST
                """;

        Files.writeString(
                videoDirectory.resolve("index.m3u8"),
                playlistContent
        );

        Resource resource = hlsService.loadPlaylist(videoId);

        assertTrue(resource.exists());
        assertTrue(resource.isReadable());
        assertEquals("index.m3u8", resource.getFilename());

        try (InputStream input = resource.getInputStream()) {

            assertEquals(
                    playlistContent,
                    new String(
                            input.readAllBytes(),
                            StandardCharsets.UTF_8
                    )
            );
        }

        verify(videoRepository).findById(videoId);
    }

    @Test
    void shouldLoadSegmentForReadyVideo()
            throws IOException {

        mockReadyVideo();

        Path videoDirectory = Files.createDirectory(
                processedRoot.resolve(videoId.toString())
        );

        byte[] segmentContent = {1, 2, 3, 4, 5};

        Files.write(
                videoDirectory.resolve("segment_000.ts"),
                segmentContent
        );

        Resource resource = hlsService.loadSegment(
                videoId,
                "segment_000.ts"
        );

        assertTrue(resource.exists());
        assertTrue(resource.isReadable());
        assertEquals("segment_000.ts", resource.getFilename());

        try (InputStream input = resource.getInputStream()) {

            assertArrayEquals(
                    segmentContent,
                    input.readAllBytes()
            );
        }

        verify(videoRepository).findById(videoId);
    }


    @Test
    void shouldRejectNonexistentVideo() {

        when(videoRepository.findById(videoId))
                .thenReturn(Optional.empty());

        assertThrows(
                VideoNotFoundException.class,
                () -> hlsService.loadPlaylist(videoId)
        );

        verify(videoRepository).findById(videoId);
    }

    @ParameterizedTest
    @EnumSource(
            value = VideoStatus.class,
            names = {"UPLOADING", "UPLOADED", "PROCESSING", "FAILED"}
    )
    void shouldRejectVideoThatIsNotReady(VideoStatus status) {

        Video video = mock(Video.class);

        when(video.getStatus()).thenReturn(status);

        when(videoRepository.findById(videoId))
                .thenReturn(Optional.of(video));

        assertThrows(
                VideoNotReadyException.class,
                () -> hlsService.loadPlaylist(videoId)
        );
    }

    @Test
    void shouldRejectMissingVideoDirectory() {

        mockReadyVideo();

        assertThrows(
                HlsFileNotFoundException.class,
                () -> hlsService.loadPlaylist(videoId)
        );
    }

    @Test
    void shouldRejectMissingPlaylist() throws IOException {

        mockReadyVideo();

        Files.createDirectory(
                processedRoot.resolve(videoId.toString())
        );

        assertThrows(
                HlsFileNotFoundException.class,
                () -> hlsService.loadPlaylist(videoId)
        );
    }

    @Test
    void shouldRejectMissingSegment() throws IOException {

        mockReadyVideo();

        Files.createDirectory(
                processedRoot.resolve(videoId.toString())
        );

        assertThrows(
                HlsFileNotFoundException.class,
                () -> hlsService.loadSegment(
                        videoId,
                        "segment_999.ts"
                )
        );
    }

    @ParameterizedTest
    @ValueSource(strings = {
            "../secret.txt",
            "..\\secret.txt",
            "index.m3u8",
            "segment_01.ts",
            "segment_000.mp4",
            "segment_-01.ts",
            "segment_000.ts.bak",
            ""
    })
    void shouldRejectInvalidSegmentNames(String filename) {

        assertThrows(
                InvalidVideoRequestException.class,
                () -> hlsService.loadSegment(videoId, filename)
        );

        verifyNoInteractions(videoRepository);
    }

    @Test
    void shouldRejectNullSegmentName() {

        assertThrows(
                InvalidVideoRequestException.class,
                () -> hlsService.loadSegment(videoId, null)
        );

        verifyNoInteractions(videoRepository);
    }

    @Test
    void shouldRejectDirectoryInsteadOfSegment()
            throws IOException {

        mockReadyVideo();

        Path videoDirectory = Files.createDirectory(
                processedRoot.resolve(videoId.toString())
        );

        Files.createDirectory(
                videoDirectory.resolve("segment_000.ts")
        );

        assertThrows(
                HlsFileNotFoundException.class,
                () -> hlsService.loadSegment(
                        videoId,
                        "segment_000.ts"
                )
        );
    }

    @Test
    void shouldRejectSegmentSymlinkOutsideVideoDirectory()
            throws IOException {

        mockReadyVideo();

        Path videoDirectory = Files.createDirectory(
                processedRoot.resolve(videoId.toString())
        );

        Path outsideFile = Files.writeString(
                tempDir.resolve("outside.ts"),
                "Test file outside processed storage"
        );

        Path symbolicLink =
                videoDirectory.resolve("segment_000.ts");

        try {

            Files.createSymbolicLink(
                    symbolicLink,
                    outsideFile
            );

        } catch (UnsupportedOperationException |
                 FileSystemException ex) {

            Assumptions.assumeTrue(
                    false,
                    "Unable to create symbolic link: "
                            + ex.getMessage()
            );
        }

        assertThrows(
                InvalidVideoRequestException.class,
                () -> hlsService.loadSegment(
                        videoId,
                        "segment_000.ts"
                )
        );
    }





}