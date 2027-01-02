package com.StreamForge.StreamForge.integration;

import com.StreamForge.StreamForge.controller.HlsController;
import com.StreamForge.StreamForge.entity.Video;
import com.StreamForge.StreamForge.enums.VideoStatus;
import com.StreamForge.StreamForge.exception.GlobalExceptionHandler;
import com.StreamForge.StreamForge.processing.FFmpegVideoProcessingService;
import com.StreamForge.StreamForge.processing.HlsRenditionSelector;
import com.StreamForge.StreamForge.metadata.FFprobeVideoMetadataService;
import com.StreamForge.StreamForge.repository.VideoRepository;
import com.StreamForge.StreamForge.service.HlsService;

import tools.jackson.databind.json.JsonMapper;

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

        String ffprobePath = System.getenv()
                .getOrDefault("FFPROBE_PATH", "ffprobe");

        UUID videoId = UUID.randomUUID();
        UUID attemptId = UUID.randomUUID();

        Path inputVideo = tempDir.resolve("input.mp4");

        Path processedRoot = tempDir.resolve("processed");

        Path videoDirectory = processedRoot.resolve(
                videoId.toString()
        );

        Files.createDirectories(videoDirectory);

        Path outputDirectory = videoDirectory.resolve(
                attemptId.toString()
        );

        VideoRepository videoRepository =
                mock(VideoRepository.class);

        Video video = mock(Video.class);

        when(video.getStatus())
                .thenReturn(VideoStatus.READY);

        when(video.getHlsPlaylistKey())
                .thenReturn(
                        videoId + "/" + attemptId + "/index.m3u8"
                );

        when(videoRepository.findById(videoId))
                .thenReturn(Optional.of(video));

        // 1. Initialize HLS service

        HlsService hlsService = new HlsService(
                processedRoot.toString(),
                videoRepository
        );

        // 2. Generate a synthetic 480p video

        Process generator = new ProcessBuilder(
                ffmpegPath,

                "-hide_banner",
                "-loglevel", "error",
                "-nostdin",
                "-y",

                "-f", "lavfi",
                "-i", "testsrc2=size=640x480:rate=25",

                "-t", "13",
                "-c:v", "libx264",
                "-preset", "ultrafast",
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

        // 3. Initialize metadata service

        FFprobeVideoMetadataService metadataService =
                new FFprobeVideoMetadataService(
                        ffprobePath,
                        30,
                        JsonMapper.builder().build()
                );

        // 4. Initialize rendition selector

        HlsRenditionSelector selector =
                new HlsRenditionSelector(
                        800, 1400, 2800, 5000
                );

        // 5. Execute adaptive HLS processing

        FFmpegVideoProcessingService processingService =
                new FFmpegVideoProcessingService(
                        ffmpegPath,
                        120,
                        metadataService,
                        selector
                );

        Path playlistPath = processingService.processVideo(
                inputVideo,
                outputDirectory
        );

        assertEquals(
                outputDirectory.resolve("index.m3u8"),
                playlistPath
        );

        assertTrue(Files.isRegularFile(playlistPath));

        // 6. Initialize controller

        MockMvc mockMvc = MockMvcBuilders
                .standaloneSetup(new HlsController(hlsService))
                .setControllerAdvice(new GlobalExceptionHandler())
                .build();

        // 7. Retrieve master playlist through HTTP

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

        // 8. Verify available renditions

        List<String> variants =
                Files.readAllLines(playlistPath)
                        .stream()
                        .map(String::trim)
                        .filter(line -> !line.isBlank())
                        .filter(line -> !line.startsWith("#"))
                        .toList();

        assertEquals(
                List.of(
                        "360p/index.m3u8",
                        "480p/index.m3u8"
                ),
                variants
        );

        // 9. Retrieve rendition playlists and segments

        for (String quality : List.of("360p", "480p")) {

            Path renditionDirectory =
                    outputDirectory.resolve(quality);

            Path mediaPlaylist =
                    renditionDirectory.resolve("index.m3u8");

            assertTrue(Files.isRegularFile(mediaPlaylist));

            mockMvc.perform(
                            get("/api/videos/{videoId}/hls/{quality}/index.m3u8",
                                    videoId, quality)
                    )
                    .andExpect(status().isOk())
                    .andExpect(content().contentType(
                            "application/vnd.apple.mpegurl"
                    ))
                    .andExpect(content().bytes(
                            Files.readAllBytes(mediaPlaylist)
                    ));

            List<String> segments =
                    Files.readAllLines(mediaPlaylist)
                            .stream()
                            .map(String::trim)
                            .filter(line -> !line.isBlank())
                            .filter(line -> !line.startsWith("#"))
                            .toList();

            assertEquals(3, segments.size());

            for (String segment : segments) {

                Path segmentPath =
                        renditionDirectory.resolve(segment);

                assertTrue(Files.isRegularFile(segmentPath));
                assertTrue(Files.size(segmentPath) > 0);

                mockMvc.perform(
                                get("/api/videos/{videoId}/hls/{quality}/{segmentName}",
                                        videoId,
                                        quality,
                                        segment)
                        )
                        .andExpect(status().isOk())
                        .andExpect(content().contentType(
                                "video/mp2t"
                        ))
                        .andExpect(content().bytes(
                                Files.readAllBytes(segmentPath)
                        ));
            }
        }

        // 10. Verify no unnecessary upscaling

        assertFalse(Files.exists(
                outputDirectory.resolve("720p")
        ));

        assertFalse(Files.exists(
                outputDirectory.resolve("1080p")
        ));

        // 11. Verify original video preservation

        assertTrue(Files.isRegularFile(inputVideo));
    }
}