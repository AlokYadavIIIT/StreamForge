package com.StreamForge.StreamForge.thumbnail;

import com.StreamForge.StreamForge.exception.ThumbnailGenerationException;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import javax.imageio.ImageIO;
import java.awt.image.BufferedImage;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class FFmpegThumbnailGenerationServiceTests {

    @TempDir
    Path tempDir;

    private String ffmpegPath() {

        String path = System.getenv("FFMPEG_PATH");

        return path == null || path.isBlank()
                ? "ffmpeg" : path;
    }

    private FFmpegThumbnailGenerationService createService() {

        return new FFmpegThumbnailGenerationService(
                ffmpegPath(), 30
        );
    }

    private Path generateVideo(String resolution)
            throws Exception {

        Path input = tempDir.resolve("input.mp4");

        Process process = new ProcessBuilder(
                ffmpegPath(),

                "-hide_banner",
                "-nostdin",
                "-loglevel", "error",

                "-f", "lavfi",
                "-i", "testsrc2=size=" + resolution + ":rate=25",

                "-t", "2",
                "-c:v", "libx264",
                "-preset", "ultrafast",
                "-pix_fmt", "yuv420p",
                "-an",

                input.toString()
        )
                .redirectErrorStream(true)
                .redirectOutput(
                        tempDir.resolve("fixture.log").toFile()
                )
                .start();

        try {

            assertTrue(
                    process.waitFor(30, TimeUnit.SECONDS),
                    "Video fixture generation timed out"
            );

            assertEquals(0, process.exitValue());

            assertTrue(Files.size(input) > 0);

            return input;

        } finally {

            if (process.isAlive()) {

                process.destroyForcibly();
                process.waitFor(5, TimeUnit.SECONDS);
            }
        }
    }

    private void assertImageDimensions(
            Path thumbnail,
            int expectedWidth,
            int expectedHeight
    ) throws Exception {

        BufferedImage image =
                ImageIO.read(thumbnail.toFile());

        assertNotNull(image);

        try {

            assertEquals(expectedWidth, image.getWidth());
            assertEquals(expectedHeight, image.getHeight());

        } finally {

            image.flush();
        }
    }

    @Test
    void shouldGenerateLandscapeThumbnail() throws Exception {

        Path input = generateVideo("640x480");

        Path output = Files.createDirectory(
                tempDir.resolve("attempt")
        );

        Path thumbnail = createService()
                .generateThumbnail(input, output, 2000);

        assertEquals(
                output.resolve("thumbnail.jpg"),
                thumbnail
        );

        assertTrue(Files.size(thumbnail) > 0);

        assertImageDimensions(thumbnail, 320, 240);

        assertTrue(Files.exists(input));

        assertFalse(Files.exists(
                output.resolve("thumbnail.part.jpg")
        ));
    }

    @Test
    void shouldPreservePortraitAspectRatio() throws Exception {

        Path input = generateVideo("480x640");

        Path output = Files.createDirectory(
                tempDir.resolve("attempt")
        );

        Path thumbnail = createService()
                .generateThumbnail(input, output, 2000);

        assertImageDimensions(thumbnail, 240, 320);
    }

    @Test
    void shouldNotUpscaleLowResolutionVideo() throws Exception {

        Path input = generateVideo("160x120");

        Path output = Files.createDirectory(
                tempDir.resolve("attempt")
        );

        Path thumbnail = createService()
                .generateThumbnail(input, output, 2000);

        assertImageDimensions(thumbnail, 160, 120);
    }

    @Test
    void shouldRejectCorruptedVideo() throws Exception {

        Path input = Files.writeString(
                tempDir.resolve("invalid.mp4"),
                "Invalid video content"
        );

        Path output = Files.createDirectory(
                tempDir.resolve("attempt")
        );

        assertThrows(
                ThumbnailGenerationException.class,
                () -> createService()
                        .generateThumbnail(input, output, 2000)
        );

        assertFalse(Files.exists(
                output.resolve("thumbnail.jpg")
        ));

        assertFalse(Files.exists(
                output.resolve("thumbnail.part.jpg")
        ));

        assertTrue(Files.exists(input));
    }

    @Test
    void shouldRejectMissingInput() throws Exception {

        Path output = Files.createDirectory(
                tempDir.resolve("attempt")
        );

        assertThrows(
                ThumbnailGenerationException.class,
                () -> createService().generateThumbnail(
                        tempDir.resolve("missing.mp4"),
                        output,
                        2000
                )
        );
    }

    @Test
    void shouldRejectInvalidDuration() throws Exception {

        Path input = Files.writeString(
                tempDir.resolve("input.mp4"), "test"
        );

        Path output = Files.createDirectory(
                tempDir.resolve("attempt")
        );

        assertThrows(
                ThumbnailGenerationException.class,
                () -> createService()
                        .generateThumbnail(input, output, 0)
        );
    }

    @Test
    void shouldHandleThumbnailTimeout() throws Exception {

        Path input = Files.writeString(
                tempDir.resolve("input.mp4"), "test"
        );

        Path output = Files.createDirectory(
                tempDir.resolve("attempt")
        );

        Process process = mock(Process.class);

        when(process.waitFor(1L, TimeUnit.SECONDS))
                .thenReturn(false);

        when(process.isAlive())
                .thenReturn(true, false);

        when(process.waitFor(5L, TimeUnit.SECONDS))
                .thenReturn(true);

        var service = spy(
                new FFmpegThumbnailGenerationService(
                        ffmpegPath(), 1
                )
        );

        doReturn(process)
                .when(service)
                .startFfmpeg(anyList(), any(Path.class));

        ThumbnailGenerationException exception =
                assertThrows(
                        ThumbnailGenerationException.class,
                        () -> service.generateThumbnail(
                                input, output, 2000
                        )
                );

        assertInstanceOf(
                TimeoutException.class,
                exception.getCause()
        );

        verify(process).destroyForcibly();

        assertFalse(Files.exists(
                output.resolve("thumbnail.part.jpg")
        ));

        assertFalse(Files.exists(
                output.resolve("thumbnail.jpg")
        ));

        assertTrue(Files.exists(input));
    }

    @Test
    void shouldHandleProcessingInterruption()
            throws Exception {

        Path input = Files.writeString(
                tempDir.resolve("input.mp4"), "test"
        );

        Path output = Files.createDirectory(
                tempDir.resolve("attempt")
        );

        Process process = mock(Process.class);

        when(process.waitFor(30L, TimeUnit.SECONDS))
                .thenThrow(new InterruptedException());

        when(process.isAlive())
                .thenReturn(true, false);

        when(process.waitFor(5L, TimeUnit.SECONDS))
                .thenReturn(true);

        var service = spy(createService());

        doReturn(process)
                .when(service)
                .startFfmpeg(anyList(), any(Path.class));

        try {

            ThumbnailGenerationException exception =
                    assertThrows(
                            ThumbnailGenerationException.class,
                            () -> service.generateThumbnail(
                                    input, output, 2000
                            )
                    );

            assertInstanceOf(
                    InterruptedException.class,
                    exception.getCause()
            );

            assertTrue(
                    Thread.currentThread().isInterrupted()
            );

            verify(process).destroyForcibly();

            assertFalse(Files.exists(
                    output.resolve("thumbnail.part.jpg")
            ));

        } finally {

            Thread.interrupted();
        }
    }

    @Test
    void shouldRejectInvalidGeneratedThumbnail()
            throws Exception {

        Path input = Files.writeString(
                tempDir.resolve("input.mp4"), "test"
        );

        Path output = Files.createDirectory(
                tempDir.resolve("attempt")
        );

        Process process = mock(Process.class);

        when(process.waitFor(30L, TimeUnit.SECONDS))
                .thenReturn(true);

        when(process.exitValue()).thenReturn(0);

        var service = spy(createService());

        doAnswer(invocation -> {

            Files.writeString(
                    output.resolve("thumbnail.part.jpg"),
                    "Not a valid JPEG"
            );

            return process;

        }).when(service).startFfmpeg(
                anyList(), any(Path.class)
        );

        assertThrows(
                ThumbnailGenerationException.class,
                () -> service.generateThumbnail(
                        input, output, 2000
                )
        );

        assertFalse(Files.exists(
                output.resolve("thumbnail.jpg")
        ));

        assertFalse(Files.exists(
                output.resolve("thumbnail.part.jpg")
        ));
    }

    @Test
    void shouldNotOverwriteExistingThumbnail()
            throws Exception {

        Path input = Files.writeString(
                tempDir.resolve("input.mp4"), "test"
        );

        Path output = Files.createDirectory(
                tempDir.resolve("attempt")
        );

        Path existing = Files.writeString(
                output.resolve("thumbnail.jpg"),
                "Existing thumbnail"
        );

        assertThrows(
                ThumbnailGenerationException.class,
                () -> createService().generateThumbnail(
                        input, output, 2000
                )
        );

        assertEquals(
                "Existing thumbnail",
                Files.readString(existing)
        );
    }
}