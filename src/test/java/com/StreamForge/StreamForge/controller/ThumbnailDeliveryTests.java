package com.StreamForge.StreamForge.controller;

import com.StreamForge.StreamForge.entity.Video;
import com.StreamForge.StreamForge.enums.VideoStatus;
import com.StreamForge.StreamForge.repository.VideoRepository;
import com.StreamForge.StreamForge.service.HlsService;
import com.StreamForge.StreamForge.exception.GlobalExceptionHandler;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

import javax.imageio.ImageIO;
import java.awt.image.BufferedImage;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Optional;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

class ThumbnailDeliveryTests {

    @TempDir
    Path tempDir;

    private UUID videoId;
    private UUID attemptId;

    private Path root;
    private Path attemptDirectory;
    private Path thumbnail;

    private VideoRepository repository;
    private Video video;
    private MockMvc mockMvc;

    @BeforeEach
    void setUp() throws Exception {

        videoId = UUID.randomUUID();
        attemptId = UUID.randomUUID();

        root = tempDir.resolve("processed");

        attemptDirectory = root
                .resolve(videoId.toString())
                .resolve(attemptId.toString());

        Files.createDirectories(attemptDirectory);

        thumbnail = attemptDirectory.resolve("thumbnail.jpg");

        BufferedImage image = new BufferedImage(
                32, 24, BufferedImage.TYPE_INT_RGB
        );

        try {

            assertTrue(
                    ImageIO.write(image, "jpg", thumbnail.toFile())
            );

        } finally {

            image.flush();
        }

        repository = mock(VideoRepository.class);
        video = mock(Video.class);

        when(repository.findById(videoId))
                .thenReturn(Optional.of(video));

        when(video.getStatus())
                .thenReturn(VideoStatus.READY);

        when(video.getHlsPlaylistKey())
                .thenReturn(
                        videoId + "/" + attemptId + "/index.m3u8"
                );

        when(video.getThumbnailKey())
                .thenReturn(
                        videoId + "/" + attemptId + "/thumbnail.jpg"
                );

        HlsService service = new HlsService(
                root.toString(),
                repository
        );

        mockMvc = MockMvcBuilders
                .standaloneSetup(
                        new ThumbnailController(service),
                        new HlsController(service)
                )
                .setControllerAdvice(new GlobalExceptionHandler())
                .build();
    }

    @Test
    void shouldDeliverThumbnailSuccessfully()
            throws Exception {

        mockMvc.perform(
                        get("/api/videos/{videoId}/thumbnail",
                                videoId)
                )
                .andExpect(status().isOk())
                .andExpect(content().contentType("image/jpeg"))
                .andExpect(content().bytes(
                        Files.readAllBytes(thumbnail)
                ))
                .andExpect(header().string(
                        "Cache-Control", "no-store"
                ));
    }

    @Test
    void shouldReturn404WhenVideoDoesNotExist()
            throws Exception {

        when(repository.findById(videoId))
                .thenReturn(Optional.empty());

        mockMvc.perform(
                        get("/api/videos/{videoId}/thumbnail",
                                videoId)
                )
                .andExpect(status().isNotFound());
    }

    @Test
    void shouldReturn404WhenThumbnailIsUnavailable()
            throws Exception {

        when(video.getThumbnailKey())
                .thenReturn(null);

        mockMvc.perform(
                        get("/api/videos/{videoId}/thumbnail",
                                videoId)
                )
                .andExpect(status().isNotFound());
    }

    @Test
    void shouldReturn404WhenThumbnailFileIsMissing()
            throws Exception {

        Files.delete(thumbnail);

        mockMvc.perform(
                        get("/api/videos/{videoId}/thumbnail",
                                videoId)
                )
                .andExpect(status().isNotFound());
    }

    @Test
    void shouldReturn404WhenThumbnailIsEmpty()
            throws Exception {

        Files.write(thumbnail, new byte[0]);

        mockMvc.perform(
                        get("/api/videos/{videoId}/thumbnail",
                                videoId)
                )
                .andExpect(status().isNotFound());
    }

    @Test
    void shouldRejectVideoThatIsNotReady()
            throws Exception {

        when(video.getStatus())
                .thenReturn(VideoStatus.PROCESSING);

        mockMvc.perform(
                        get("/api/videos/{videoId}/thumbnail",
                                videoId)
                )
                .andExpect(status().isConflict());
    }

    @Test
    void shouldRejectThumbnailFromDifferentAttempt()
            throws Exception {

        UUID abandonedAttempt = UUID.randomUUID();

        when(video.getThumbnailKey())
                .thenReturn(
                        videoId + "/" + abandonedAttempt
                                + "/thumbnail.jpg"
                );

        mockMvc.perform(
                        get("/api/videos/{videoId}/thumbnail",
                                videoId)
                )
                .andExpect(status().isInternalServerError());
    }

    @Test
    void shouldNotFallBackToAbandonedThumbnail()
            throws Exception {

        Path abandoned = root
                .resolve(videoId.toString())
                .resolve(UUID.randomUUID().toString());

        Files.createDirectories(abandoned);

        Files.copy(
                thumbnail,
                abandoned.resolve("thumbnail.jpg")
        );

        Files.delete(thumbnail);

        mockMvc.perform(
                        get("/api/videos/{videoId}/thumbnail",
                                videoId)
                )
                .andExpect(status().isNotFound());
    }

    @Test
    void shouldNotExposeThumbnailThroughSegmentEndpoint()
            throws Exception {

        mockMvc.perform(
                        get("/api/videos/{videoId}/hls/thumbnail.jpg",
                                videoId)
                )
                .andExpect(status().isBadRequest());
    }

    @Test
    void shouldSupportLegacyVideoWithoutThumbnail()
            throws Exception {

        when(video.getHlsPlaylistKey())
                .thenReturn(videoId + "/index.m3u8");

        when(video.getThumbnailKey())
                .thenReturn(null);

        mockMvc.perform(
                        get("/api/videos/{videoId}/thumbnail",
                                videoId)
                )
                .andExpect(status().isNotFound());
    }
}