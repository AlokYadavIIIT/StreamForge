package com.StreamForge.StreamForge.integration;

import com.StreamForge.StreamForge.controller.HlsController;
import com.StreamForge.StreamForge.entity.Video;
import com.StreamForge.StreamForge.enums.VideoStatus;
import com.StreamForge.StreamForge.exception.GlobalExceptionHandler;
import com.StreamForge.StreamForge.processing.FFmpegVideoProcessingService;
import com.StreamForge.StreamForge.repository.VideoRepository;
import com.StreamForge.StreamForge.service.HlsService;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

import java.nio.file.Files;
import java.nio.file.Path;

import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

class HlsProcessingIntegrationTests {

    @TempDir
    Path tempDir;

    @Test
    void shouldProcessAndDeliverHlsVideo() throws Exception {

        String ffmpegPath = System.getenv()
                .getOrDefault("FFMPEG_PATH", "ffmpeg");

        UUID videoId = UUID.randomUUID();

        Path inputVideo = tempDir.resolve("input.mp4");

        Path processedRoot = tempDir.resolve("processed");

        VideoRepository videoRepository =
                mock(VideoRepository.class);

        Video video = mock(Video.class);

        when(video.getStatus())
                .thenReturn(VideoStatus.READY);

        when(videoRepository.findById(videoId))
                .thenReturn(Optional.of(video));

        // 1. Initialize real HLS service

        HlsService hlsService = new HlsService(
                processedRoot.toString(),
                videoRepository
        );

        // 2. Generate a synthetic MP4 video

        Process generator = new ProcessBuilder(
                ffmpegPath,
                "-hide_banner",
                "-loglevel", "error",
                "-nostdin",
                "-y",
                "-f", "lavfi",
                "-i", "testsrc2=size=320x240:rate=25",
                "-t", "13",
                "-c:v", "libx264",
                "-pix_fmt", "yuv420p",
                "-an",
                inputVideo.toString()
        )
                .redirectErrorStream(true)
                .redirectOutput(
                        tempDir.resolve("generator.log").toFile()
                )
                .start();

        try {

            assertTrue(
                    generator.waitFor(60, TimeUnit.SECONDS),
                    "Test video generation timed out"
            );

            assertEquals(
                    0,
                    generator.exitValue(),
                    "FFmpeg failed to generate test video"
            );

        } finally {

            if (generator.isAlive()) {

                generator.destroyForcibly();
                generator.waitFor(5, TimeUnit.SECONDS);
            }
        }

        assertTrue(Files.size(inputVideo) > 0);

        // 3. Execute real FFmpeg processing

        FFmpegVideoProcessingService processingService =
                new FFmpegVideoProcessingService(
                        ffmpegPath,
                        120
                );

        Path outputDirectory = processedRoot.resolve(
                videoId.toString()
        );

        Path playlistPath = processingService.processVideo(
                inputVideo,
                outputDirectory
        );

        assertEquals(
                "index.m3u8",
                playlistPath.getFileName().toString()
        );

        assertTrue(Files.isRegularFile(playlistPath));

        // 4. Initialize real controller

        MockMvc mockMvc = MockMvcBuilders
                .standaloneSetup(new HlsController(hlsService))
                .setControllerAdvice(new GlobalExceptionHandler())
                .build();

        // 5. Retrieve generated playlist through HTTP

        mockMvc.perform(
                        get("/api/videos/{videoId}/hls/index.m3u8",
                                videoId)
                )
                .andExpect(status().isOk())
                .andExpect(content().contentType(
                        "application/vnd.apple.mpegurl"
                ))
                .andExpect(content().bytes(
                        Files.readAllBytes(playlistPath)
                ));

        // 6. Extract segment names from playlist

        List<String> segments = Files.readAllLines(playlistPath)
                .stream()
                .map(String::trim)
                .filter(line -> !line.isBlank())
                .filter(line -> !line.startsWith("#"))
                .toList();

        assertFalse(segments.isEmpty());

        // 7. Retrieve every generated segment through HTTP

        for (String segment : segments) {

            Path segmentPath =
                    outputDirectory.resolve(segment);

            assertTrue(Files.isRegularFile(segmentPath));
            assertTrue(Files.size(segmentPath) > 0);

            mockMvc.perform(
                            get("/api/videos/{videoId}/hls/{segmentName}",
                                    videoId,
                                    segment)
                    )
                    .andExpect(status().isOk())
                    .andExpect(content().contentType("video/mp2t"))
                    .andExpect(content().bytes(
                            Files.readAllBytes(segmentPath)
                    ));
        }
    }
}