package com.StreamForge.StreamForge.metadata;

import com.StreamForge.StreamForge.exception.VideoMetadataExtractionException;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import tools.jackson.databind.json.JsonMapper;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.*;

import java.io.IOException;
import java.util.concurrent.atomic.AtomicReference;

import static org.mockito.Mockito.*;

import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

class FFprobeVideoMetadataServiceTests {

    @TempDir
    Path tempDir;

    private FFprobeVideoMetadataService metadataService;

    @BeforeEach
    void setUp() {

        String ffprobePath = System.getenv()
                .getOrDefault("FFPROBE_PATH", "ffprobe");

        metadataService = new FFprobeVideoMetadataService(
                ffprobePath,
                30,
                JsonMapper.builder().build()
        );
    }

    @Test
    void shouldExtractMetadataFromValidVideo()
            throws Exception {

        String ffmpegPath = System.getenv()
                .getOrDefault("FFMPEG_PATH", "ffmpeg");

        Path inputVideo = tempDir.resolve("test video.mp4");
        Path logFile = tempDir.resolve("generator.log");

        Process generator = new ProcessBuilder(
                ffmpegPath,
                "-hide_banner",
                "-loglevel", "error",
                "-nostdin",
                "-y",
                "-f", "lavfi",
                "-i", "testsrc2=size=320x240:rate=25",
                "-t", "3",
                "-c:v", "libx264",
                "-pix_fmt", "yuv420p",
                "-an",
                inputVideo.toString()
        )
                .redirectErrorStream(true)
                .redirectOutput(logFile.toFile())
                .start();

        try {

            assertTrue(
                    generator.waitFor(60, TimeUnit.SECONDS),
                    "Test video generation timed out"
            );

            assertEquals(
                    0,
                    generator.exitValue(),
                    () -> "FFmpeg video generation failed. See "
                            + logFile
            );

        } finally {

            if (generator.isAlive()) {
                generator.destroyForcibly();
                generator.waitFor(5, TimeUnit.SECONDS);
            }
        }

        VideoMetadata metadata =
                metadataService.extractMetadata(inputVideo);

        assertEquals(3000L, metadata.durationMillis());
        assertEquals(320, metadata.width());
        assertEquals(240, metadata.height());
        assertEquals("h264", metadata.videoCodec());

    }

    @Test
    void shouldRejectMissingInputVideo() {

        Path missingVideo =
                tempDir.resolve("missing.mp4");

        assertThrows(
                VideoMetadataExtractionException.class,
                () -> metadataService.extractMetadata(
                        missingVideo
                )
        );
    }

    @Test
    void shouldRejectInvalidVideo() throws Exception {

        Path invalidVideo = Files.writeString(
                tempDir.resolve("invalid.mp4"),
                "This is not a real MP4 video."
        );

        assertThrows(
                VideoMetadataExtractionException.class,
                () -> metadataService.extractMetadata(
                        invalidVideo
                )
        );
    }

    @Test
    void shouldHandleMissingFFprobeExecutable()
            throws Exception {

        Path inputVideo = Files.writeString(
                tempDir.resolve("input.mp4"),
                "Test input"
        );

        FFprobeVideoMetadataService service =
                new FFprobeVideoMetadataService(
                        tempDir.resolve("missing-ffprobe.exe")
                                .toString(),
                        30,
                        JsonMapper.builder().build()
                );

        VideoMetadataExtractionException exception =
                assertThrows(
                        VideoMetadataExtractionException.class,
                        () -> service.extractMetadata(inputVideo)
                );

        assertInstanceOf(
                IOException.class,
                exception.getCause()
        );
    }

    @Test
    void shouldTerminateProcessWhenTimeoutOccurs()
            throws Exception {

        Path inputVideo = Files.writeString(
                tempDir.resolve("input.mp4"),
                "Test input"
        );

        Process process = mock(Process.class);

        FFprobeVideoMetadataService service =
                spy(metadataService);

        AtomicReference<Path> outputFile =
                new AtomicReference<>();

        doAnswer(invocation -> {

            outputFile.set(invocation.getArgument(1));

            return process;

        }).when(service).startProbe(
                anyList(),
                any(Path.class)
        );

        when(process.waitFor(30, TimeUnit.SECONDS))
                .thenReturn(false);

        when(process.isAlive())
                .thenReturn(true, false);

        when(process.waitFor(5, TimeUnit.SECONDS))
                .thenReturn(true);

        VideoMetadataExtractionException exception =
                assertThrows(
                        VideoMetadataExtractionException.class,
                        () -> service.extractMetadata(inputVideo)
                );

        assertEquals(
                "FFprobe execution timed out",
                exception.getMessage()
        );

        verify(process).destroyForcibly();

        assertNotNull(outputFile.get());
        assertFalse(Files.exists(outputFile.get()));
    }

    @Test
    void shouldHandleInterruptedProcessing()
            throws Exception {

        Path inputVideo = Files.writeString(
                tempDir.resolve("input.mp4"),
                "Test input"
        );

        Process process = mock(Process.class);

        FFprobeVideoMetadataService service =
                spy(metadataService);

        AtomicReference<Path> outputFile =
                new AtomicReference<>();

        doAnswer(invocation -> {

            outputFile.set(invocation.getArgument(1));

            return process;

        }).when(service).startProbe(
                anyList(),
                any(Path.class)
        );

        when(process.waitFor(30, TimeUnit.SECONDS))
                .thenThrow(new InterruptedException(
                        "Simulated interruption"
                ));

        when(process.isAlive())
                .thenReturn(true, false);

        when(process.waitFor(5, TimeUnit.SECONDS))
                .thenReturn(true);

        try {

            VideoMetadataExtractionException exception =
                    assertThrows(
                            VideoMetadataExtractionException.class,
                            () -> service.extractMetadata(inputVideo)
                    );

            assertInstanceOf(
                    InterruptedException.class,
                    exception.getCause()
            );

            assertTrue(
                    Thread.currentThread().isInterrupted()
            );

            verify(process).destroyForcibly();

            assertNotNull(outputFile.get());
            assertFalse(Files.exists(outputFile.get()));

        } finally {

            Thread.interrupted();
        }
    }

    @ParameterizedTest
    @ValueSource(strings = {
            "{invalid-json",

            "{\"streams\":[],\"format\":{\"duration\":\"10\"}}",

            "{\"streams\":[{\"width\":320,\"height\":240,\"codec_name\":\"h264\"}]}",

            "{\"streams\":[{\"width\":320,\"height\":240,\"codec_name\":\"h264\"}],\"format\":{\"duration\":\"N/A\"}}",

            "{\"streams\":[{\"width\":320,\"height\":240,\"codec_name\":\"h264\"}],\"format\":{\"duration\":\"0\"}}",

            "{\"streams\":[{\"width\":320.5,\"height\":240,\"codec_name\":\"h264\"}],\"format\":{\"duration\":\"10\"}}",

            "{\"streams\":[{\"width\":320,\"height\":-240,\"codec_name\":\"h264\"}],\"format\":{\"duration\":\"10\"}}",

            "{\"streams\":[{\"width\":320,\"height\":240}],\"format\":{\"duration\":\"10\"}}",

            "{\"streams\":[{\"width\":320,\"height\":240,\"codec_name\":123}],\"format\":{\"duration\":\"10\"}}"
    })
    void shouldRejectInvalidMetadata(String json)
            throws Exception {

        Path inputVideo = Files.writeString(
                tempDir.resolve("input.mp4"),
                "Test input"
        );

        Process process = mock(Process.class);

        FFprobeVideoMetadataService service =
                spy(metadataService);

        AtomicReference<Path> outputFile =
                new AtomicReference<>();

        doAnswer(invocation -> {

            Path jsonFile = invocation.getArgument(1);

            outputFile.set(jsonFile);

            Files.writeString(jsonFile, json);

            return process;

        }).when(service).startProbe(
                anyList(),
                any(Path.class)
        );

        when(process.waitFor(30, TimeUnit.SECONDS))
                .thenReturn(true);

        when(process.exitValue()).thenReturn(0);

        assertThrows(
                VideoMetadataExtractionException.class,
                () -> service.extractMetadata(inputVideo)
        );

        assertNotNull(outputFile.get());
        assertTrue(Files.notExists(outputFile.get()));
    }
}