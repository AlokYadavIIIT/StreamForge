package com.StreamForge.StreamForge.processing;

import com.StreamForge.StreamForge.exception.VideoProcessingException;
import com.StreamForge.StreamForge.exception.VideoMetadataExtractionException;
import com.StreamForge.StreamForge.metadata.VideoMetadata;
import com.StreamForge.StreamForge.metadata.VideoMetadataService;
import com.StreamForge.StreamForge.metadata.FFprobeVideoMetadataService;

import tools.jackson.databind.json.JsonMapper;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class FFmpegVideoProcessingServiceTests {

    @TempDir
    Path tempDirectory;

    private final HlsRenditionSelector selector =
            new HlsRenditionSelector(
                    800, 1400, 2800, 5000
            );

    private String getFfmpegPath() {

        String path = System.getenv("FFMPEG_PATH");

        return path == null || path.isBlank()
                ? "ffmpeg" : path;
    }

    private String getFfprobePath() {

        String path = System.getenv("FFPROBE_PATH");

        return path == null || path.isBlank()
                ? "ffprobe" : path;
    }

    private VideoMetadataService realMetadataService() {

        return new FFprobeVideoMetadataService(
                getFfprobePath(),
                30,
                JsonMapper.builder().build()
        );
    }

    private VideoMetadataService mockMetadataService() {

        VideoMetadataService service =
                mock(VideoMetadataService.class);

        when(service.extractMetadata(any(Path.class)))
                .thenReturn(new VideoMetadata(
                        13000, 320, 240, "h264"
                ));

        return service;
    }

    private FFmpegVideoProcessingService createService() {

        return new FFmpegVideoProcessingService(
                getFfmpegPath(),
                300,
                realMetadataService(),
                selector
        );
    }

    private void generateSampleVideo(
            Path output,
            String resolution
    ) throws IOException, InterruptedException {

        Path logFile = tempDirectory.resolve("fixture.log");

        Process process = new ProcessBuilder(
                getFfmpegPath(),

                "-hide_banner",
                "-nostdin",
                "-f", "lavfi",

                "-i", "testsrc2=size="
                + resolution + ":rate=25",

                "-t", "13",
                "-c:v", "libx264",
                "-preset", "ultrafast",
                "-pix_fmt", "yuv420p",
                "-an",

                output.toString()
        )
                .redirectErrorStream(true)
                .redirectOutput(logFile.toFile())
                .start();

        try {

            assertTrue(
                    process.waitFor(60, TimeUnit.SECONDS),
                    "Sample video generation timed out"
            );

            assertEquals(0, process.exitValue(),
                    "Sample video generation failed: " + logFile);

            assertTrue(Files.isRegularFile(output));

        } finally {

            if (process.isAlive()) {

                process.destroyForcibly();
                process.waitFor(5, TimeUnit.SECONDS);
            }
        }
    }

    @Test
    void shouldConvertMp4ToHlsSuccessfully()
            throws Exception {

        Path input = tempDirectory.resolve("input.mp4");
        Path output = tempDirectory.resolve("hls");

        generateSampleVideo(input, "320x240");

        Path playlist =
                createService().processVideo(input, output);

        assertEquals(
                output.resolve("index.m3u8"),
                playlist
        );

        assertTrue(Files.isRegularFile(playlist));
        assertTrue(Files.size(playlist) > 0);

        assertTrue(Files.isRegularFile(
                output.resolve("ffmpeg.log")
        ));

        assertTrue(Files.isRegularFile(input));

        Path renditionDirectory =
                output.resolve("240p");

        assertTrue(Files.isRegularFile(
                renditionDirectory.resolve("index.m3u8")
        ));

        try (var files = Files.list(renditionDirectory)) {

            long count = files
                    .filter(path ->
                            path.toString().endsWith(".ts"))
                    .count();

            assertTrue(count >= 2);
        }
    }

    @Test
    void shouldThrowExceptionWhenInputFileIsMissing() {

        Path input =
                tempDirectory.resolve("missing.mp4");

        Path output =
                tempDirectory.resolve("hls");

        VideoProcessingException exception =
                assertThrows(
                        VideoProcessingException.class,
                        () -> createService()
                                .processVideo(input, output)
                );

        assertEquals(
                "Input video is missing or unreadable",
                exception.getMessage()
        );

        assertFalse(Files.exists(output));
    }

    @Test
    void shouldRejectInvalidVideoFile()
            throws IOException {

        Path input = tempDirectory.resolve("invalid.mp4");
        Path output = tempDirectory.resolve("hls");

        Files.writeString(input, "Invalid video content");

        assertThrows(
                VideoMetadataExtractionException.class,
                () -> createService()
                        .processVideo(input, output)
        );

        assertFalse(Files.exists(output));
        assertTrue(Files.exists(input));
    }

    @Test
    void shouldRejectCorruptedVideoDuringFfmpegExecution()
            throws IOException {

        Path input = tempDirectory.resolve("invalid.mp4");
        Path output = tempDirectory.resolve("hls");

        Files.writeString(input, "Invalid video content");

        var service = new FFmpegVideoProcessingService(
                getFfmpegPath(),
                300,
                mockMetadataService(),
                selector
        );

        VideoProcessingException exception =
                assertThrows(
                        VideoProcessingException.class,
                        () -> service.processVideo(input, output)
                );

        assertTrue(exception.getMessage().contains(
                "FFmpeg failed with exit code"
        ));

        assertFalse(Files.exists(output));
        assertTrue(Files.exists(input));
    }

    @Test
    void shouldHandleFfmpegExecutionFailure()
            throws Exception {

        Path input = tempDirectory.resolve("input.mp4");
        Path output = tempDirectory.resolve("hls");

        generateSampleVideo(input, "320x240");

        String invalidFfmpegPath = tempDirectory
                .resolve("nonexistent-ffmpeg.exe")
                .toString();

        var service = new FFmpegVideoProcessingService(
                invalidFfmpegPath,
                300,
                realMetadataService(),
                selector
        );

        VideoProcessingException exception =
                assertThrows(
                        VideoProcessingException.class,
                        () -> service.processVideo(input, output)
                );

        assertEquals(
                "Video processing failed",
                exception.getMessage()
        );

        assertInstanceOf(
                IOException.class,
                exception.getCause()
        );

        assertFalse(Files.exists(output));
        assertTrue(Files.exists(input));
    }

    @Test
    void shouldTerminateProcessWhenTimeoutOccurs()
            throws Exception {

        Path input = tempDirectory.resolve("input.mp4");
        Path output = tempDirectory.resolve("hls");

        Files.writeString(input, "Test input");

        Process mockProcess = mock(Process.class);

        when(mockProcess.waitFor(1L, TimeUnit.SECONDS))
                .thenReturn(false);

        when(mockProcess.isAlive())
                .thenReturn(true, false);

        when(mockProcess.waitFor(5L, TimeUnit.SECONDS))
                .thenReturn(true);

        var service = spy(
                new FFmpegVideoProcessingService(
                        getFfmpegPath(),
                        1,
                        mockMetadataService(),
                        selector
                )
        );

        doAnswer(invocation -> {

            Path logFile = invocation.getArgument(1);

            Files.writeString(
                    logFile,
                    "Simulated FFmpeg processing"
            );

            Files.writeString(
                    output.resolve("240p")
                            .resolve("segment_000.ts"),
                    "Incomplete segment"
            );

            return mockProcess;

        }).when(service).startFfmpeg(
                anyList(), any(Path.class)
        );

        VideoProcessingException exception =
                assertThrows(
                        VideoProcessingException.class,
                        () -> service.processVideo(input, output)
                );

        assertEquals(
                "Video processing timed out",
                exception.getMessage()
        );

        verify(mockProcess).destroyForcibly();

        assertFalse(Files.exists(output));
        assertTrue(Files.exists(input));
    }

    @Test
    void shouldGeneratePlaylistWithValidSegments()
            throws Exception {

        Path input = tempDirectory.resolve("input.mp4");
        Path output = tempDirectory.resolve("hls");

        generateSampleVideo(input, "320x240");

        Path master =
                createService().processVideo(input, output);

        List<String> masterLines =
                Files.readAllLines(master);

        assertEquals("#EXTM3U", masterLines.getFirst());

        assertTrue(masterLines.contains("240p/index.m3u8"));

        Path renditionDirectory = output.resolve("240p");

        List<String> lines = Files.readAllLines(
                renditionDirectory.resolve("index.m3u8")
        );

        assertEquals("#EXTM3U", lines.getFirst());

        assertTrue(lines.contains("#EXT-X-PLAYLIST-TYPE:VOD"));
        assertTrue(lines.contains("#EXT-X-ENDLIST"));

        var segments = lines.stream()
                .filter(line -> !line.isBlank())
                .filter(line -> !line.startsWith("#"))
                .toList();

        assertEquals(3, segments.size());

        for (String segment : segments) {

            assertTrue(segment.matches(
                    "segment_[0-9]{3,}\\.ts"
            ));

            Path path = renditionDirectory
                    .resolve(segment)
                    .normalize();

            assertEquals(renditionDirectory, path.getParent());
            assertTrue(Files.isRegularFile(path));
            assertTrue(Files.size(path) > 0);
        }

        assertEquals(
                segments.size(),
                segments.stream().distinct().count()
        );
    }

    @Test
    void shouldGenerateMultipleRenditions()
            throws Exception {

        Path input = tempDirectory.resolve("input.mp4");
        Path output = tempDirectory.resolve("hls");

        generateSampleVideo(input, "1280x720");

        Path master =
                createService().processVideo(input, output);

        List<String> lines = Files.readAllLines(master);

        for (String quality :
                List.of("360p", "480p", "720p")) {

            assertTrue(lines.contains(
                    quality + "/index.m3u8"
            ));

            assertTrue(Files.isRegularFile(
                    output.resolve(quality)
                            .resolve("index.m3u8")
            ));

            assertTrue(Files.isRegularFile(
                    output.resolve(quality)
                            .resolve("segment_000.ts")
            ));
        }

        assertFalse(Files.exists(output.resolve("1080p")));

        assertTrue(Files.exists(input));
    }
}