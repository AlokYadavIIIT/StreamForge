package com.StreamForge.StreamForge.processing;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.*;

import com.StreamForge.StreamForge.exception.VideoProcessingException;

import static org.mockito.Mockito.*;

class FFmpegVideoProcessingServiceTests {

    @TempDir
    Path tempDirectory;

    private String getFfmpegPath() {

        String configuredPath = System.getenv("FFMPEG_PATH");

        return configuredPath == null || configuredPath.isBlank()
                ? "ffmpeg"
                : configuredPath;
    }

    @Test
    void shouldConvertMp4ToHlsSuccessfully()
            throws IOException, InterruptedException {

        // Arrange
        Path input = tempDirectory.resolve("input.mp4");

        Path output = tempDirectory.resolve("hls");

        generateSampleVideo(input);

        VideoProcessingService service =
                new FFmpegVideoProcessingService(
                        getFfmpegPath(), 300);

        // Act
        Path playlist = service.processVideo(input, output);

        // Assert
        assertEquals(
                output.resolve("playlist.m3u8"),
                playlist);

        assertTrue(Files.isRegularFile(playlist));

        assertTrue(Files.size(playlist) > 0);

        assertTrue(Files.isRegularFile(
                output.resolve("ffmpeg.log")));

        assertTrue(Files.isRegularFile(input),
                "Original video must be preserved");

        try (var files = Files.list(output)) {

            long segmentCount = files
                    .filter(path -> path.toString().endsWith(".ts"))
                    .count();

            assertTrue(segmentCount >= 2,
                    "Expected multiple HLS segments");
        }
    }

    private void generateSampleVideo(Path output)
            throws IOException, InterruptedException {

        Path logFile = tempDirectory.resolve("fixture.log");

        Process process = new ProcessBuilder(
                getFfmpegPath(),

                "-hide_banner",
                "-nostdin",

                "-f", "lavfi",
                "-i", "testsrc2=size=320x240:rate=25",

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
                    process.waitFor(30, TimeUnit.SECONDS),
                    "Sample video generation timed out");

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
    void shouldThrowExceptionWhenInputFileIsMissing() {

        // Arrange
        Path input = tempDirectory.resolve("missing.mp4");

        Path output = tempDirectory.resolve("hls");

        VideoProcessingService service =
                new FFmpegVideoProcessingService(
                        getFfmpegPath(), 300);

        assertFalse(Files.exists(input));

        // Act and Assert
        VideoProcessingException exception =
                assertThrows(
                        VideoProcessingException.class,
                        () -> service.processVideo(input, output)
                );

        assertEquals(
                "Input video is missing or unreadable",
                exception.getMessage());

        assertFalse(Files.exists(output),
                "Output directory must not be created");
    }

    @Test
    void shouldRejectInvalidVideoFile() throws IOException {

        // Arrange
        Path input = tempDirectory.resolve("invalid.mp4");

        Path output = tempDirectory.resolve("hls");

        Files.writeString(input,
                "This is not a valid video file.");

        VideoProcessingService service =
                new FFmpegVideoProcessingService(
                        getFfmpegPath(), 300);

        // Act and Assert
        VideoProcessingException exception =
                assertThrows(
                        VideoProcessingException.class,
                        () -> service.processVideo(input, output)
                );

        assertTrue(exception.getMessage().contains(
                "FFmpeg failed with exit code"));

        // Verify failure cleanup
        assertFalse(Files.exists(output),
                "Incomplete output must be cleaned up");

        // Verify original file preservation
        assertTrue(Files.exists(input),
                "Original input file must not be deleted");
    }

    @Test
    void shouldHandleFfmpegExecutionFailure()
            throws IOException, InterruptedException {

        // Arrange
        Path input = tempDirectory.resolve("input.mp4");

        Path output = tempDirectory.resolve("hls");

        generateSampleVideo(input);

        String invalidFfmpegPath = tempDirectory
                .resolve("nonexistent-ffmpeg.exe")
                .toString();

        VideoProcessingService service =
                new FFmpegVideoProcessingService(
                        invalidFfmpegPath, 300);

        // Act and Assert
        VideoProcessingException exception =
                assertThrows(
                        VideoProcessingException.class,
                        () -> service.processVideo(input, output)
                );

        assertEquals(
                "Video processing failed",
                exception.getMessage());

        assertInstanceOf(
                IOException.class,
                exception.getCause());

        assertFalse(Files.exists(output),
                "Failed output directory must be removed");

        assertTrue(Files.exists(input),
                "Original video must be preserved");
    }

    @Test
    void shouldTerminateProcessWhenTimeoutOccurs()
            throws IOException, InterruptedException {

        // Arrange
        Path input = tempDirectory.resolve("input.mp4");

        Path output = tempDirectory.resolve("hls");

        Files.writeString(input, "Test input");

        Process mockProcess = mock(Process.class);

        // Simulate processing timeout
        when(mockProcess.waitFor(1L, TimeUnit.SECONDS))
                .thenReturn(false);

        // Simulate process termination
        when(mockProcess.isAlive())
                .thenReturn(true, false);

        when(mockProcess.waitFor(5L, TimeUnit.SECONDS))
                .thenReturn(true);

        FFmpegVideoProcessingService service = spy(
                new FFmpegVideoProcessingService(
                        getFfmpegPath(), 1));

        // Simulate FFmpeg generating incomplete output
        doAnswer(invocation -> {

            Path logFile = invocation.getArgument(1);

            Files.writeString(logFile,
                    "Simulated FFmpeg processing");

            Files.writeString(
                    logFile.resolveSibling("segment_000.ts"),
                    "Incomplete segment");

            return mockProcess;

        }).when(service).startFfmpeg(
                anyList(), any(Path.class));

        // Act and Assert
        VideoProcessingException exception =
                assertThrows(
                        VideoProcessingException.class,
                        () -> service.processVideo(input, output)
                );

        assertEquals(
                "Video processing timed out",
                exception.getMessage());

        // Verify termination was requested
        verify(mockProcess).destroyForcibly();

        // Verify cleanup
        assertFalse(Files.exists(output),
                "Incomplete output must be removed");

        assertTrue(Files.exists(input),
                "Original input must be preserved");
    }

    @Test
    void shouldGeneratePlaylistWithValidSegments()
            throws IOException, InterruptedException {

        // Arrange
        Path input = tempDirectory.resolve("input.mp4");

        Path output = tempDirectory.resolve("hls");

        generateSampleVideo(input);

        VideoProcessingService service =
                new FFmpegVideoProcessingService(
                        getFfmpegPath(), 300);

        // Act
        Path playlist = service.processVideo(input, output);

        var lines = Files.readAllLines(playlist);

        // Verify playlist structure
        assertEquals("#EXTM3U", lines.getFirst());

        assertTrue(lines.contains(
                "#EXT-X-PLAYLIST-TYPE:VOD"));

        assertTrue(lines.contains("#EXT-X-ENDLIST"));

        // Extract segment references
        var segmentNames = lines.stream()
                .filter(line -> !line.isBlank())
                .filter(line -> !line.startsWith("#"))
                .toList();

        assertEquals(3, segmentNames.size());

        // Verify every referenced segment
        for (String segmentName : segmentNames) {

            assertTrue(
                    segmentName.matches("segment_[0-9]{3,}\\.ts"),
                    "Unexpected segment filename");

            Path segmentPath = output
                    .resolve(segmentName)
                    .normalize();

            assertEquals(output, segmentPath.getParent());

            assertTrue(Files.isRegularFile(segmentPath),
                    "Missing segment: " + segmentName);

            assertTrue(Files.size(segmentPath) > 0,
                    "Empty segment: " + segmentName);
        }

        // Verify references are unique
        assertEquals(
                segmentNames.size(),
                segmentNames.stream().distinct().count());
    }





}