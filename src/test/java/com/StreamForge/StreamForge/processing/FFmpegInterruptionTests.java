package com.StreamForge.StreamForge.processing;

import com.StreamForge.StreamForge.exception.VideoProcessingException;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class FFmpegInterruptionTests {

    @TempDir
    Path tempDir;

    @Test
    void shouldCleanUpWhenProcessingIsInterrupted()
            throws Exception {

        Path inputPath = Files.writeString(
                tempDir.resolve("input.mp4"),
                "Test video"
        );

        Path outputDirectory =
                tempDir.resolve("hls");

        FFmpegVideoProcessingService service = spy(
                new FFmpegVideoProcessingService(
                        "ffmpeg", 30
                )
        );

        Process process = mock(Process.class);

        AtomicBoolean alive = new AtomicBoolean(true);

        doReturn(process)
                .when(service)
                .startFfmpeg(anyList(), any(Path.class));

        when(process.waitFor(30, TimeUnit.SECONDS))
                .thenThrow(new InterruptedException(
                        "Simulated FFmpeg interruption"
                ));

        when(process.isAlive())
                .thenAnswer(invocation -> alive.get());

        when(process.destroyForcibly())
                .thenAnswer(invocation -> {

                    alive.set(false);

                    return process;
                });

        when(process.waitFor(5, TimeUnit.SECONDS))
                .thenReturn(true);

        try {

            VideoProcessingException exception =
                    assertThrows(
                            VideoProcessingException.class,
                            () -> service.processVideo(
                                    inputPath,
                                    outputDirectory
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

            assertFalse(alive.get());

            assertTrue(Files.notExists(outputDirectory));

        } finally {

            Thread.interrupted();
        }
    }
}