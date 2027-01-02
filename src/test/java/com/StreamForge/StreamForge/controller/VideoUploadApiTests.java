package com.StreamForge.StreamForge.controller;

import com.StreamForge.StreamForge.exception.GlobalExceptionHandler;
import com.StreamForge.StreamForge.repository.VideoRepository;
import com.StreamForge.StreamForge.service.VideoService;
import com.StreamForge.StreamForge.storage.StorageService;
import com.StreamForge.StreamForge.validation.VideoValidator;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import org.springframework.mock.web.MockMultipartFile;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.transaction.PlatformTransactionManager;

import java.nio.charset.StandardCharsets;

import static org.mockito.Mockito.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

import java.io.IOException;
import java.io.InputStream;

import com.StreamForge.StreamForge.thumbnail.ThumbnailStorageCleanup;

class VideoUploadApiTests {

    private MockMvc mockMvc;

    private VideoRepository videoRepository;
    private StorageService storageService;

    @BeforeEach
    void setUp() {

        videoRepository = mock(VideoRepository.class);

        storageService = mock(StorageService.class);

        PlatformTransactionManager transactionManager =
                mock(PlatformTransactionManager.class);

        VideoValidator videoValidator =
                new VideoValidator("100MB");

        VideoService videoService = new VideoService(
                videoRepository,
                storageService,
                transactionManager,
                videoValidator,
                mock(ThumbnailStorageCleanup.class)
        );

        mockMvc = MockMvcBuilders
                .standaloneSetup(new VideoController(videoService))
                .setControllerAdvice(new GlobalExceptionHandler())
                .build();
    }

    @Test
    void shouldReturnBadRequestForInvalidVideo()
            throws Exception {

        // Arrange
        MockMultipartFile metadata = new MockMultipartFile(
                "metadata",
                "",
                "application/json",
                """
                {
                    "title": "Test Video",
                    "description": "Invalid upload test"
                }
                """.getBytes(StandardCharsets.UTF_8)
        );

        MockMultipartFile file = new MockMultipartFile(
                "file",
                "invalid.mp4",
                "video/mp4",
                "This is not a valid video".getBytes(
                        StandardCharsets.UTF_8)
        );

        // Act and Assert
        mockMvc.perform(
                        multipart("/api/videos")
                                .file(metadata)
                                .file(file)
                )
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.status").value(400))
                .andExpect(jsonPath("$.title")
                        .value("Invalid Video File"))
                .andExpect(jsonPath("$.detail")
                        .value("Invalid MP4 file signature"));

        verifyNoInteractions(
                videoRepository,
                storageService
        );
    }

    @Test
    void shouldReturnInternalServerErrorWhenStorageFails()
            throws Exception {

        // Arrange
        MockMultipartFile metadata = new MockMultipartFile(
                "metadata",
                "",
                "application/json",
                """
                {
                    "title": "Test Video",
                    "description": "Storage failure test"
                }
                """.getBytes(StandardCharsets.UTF_8)
        );

        byte[] mp4Header = {
                0, 0, 0, 24,
                'f', 't', 'y', 'p',
                'i', 's', 'o', 'm',
                0, 0, 2, 0,
                'i', 's', 'o', 'm',
                'm', 'p', '4', '2'
        };

        MockMultipartFile file = new MockMultipartFile(
                "file",
                "video.mp4",
                "video/mp4",
                mp4Header
        );

        when(storageService.store(
                any(InputStream.class), eq("mp4")))
                .thenThrow(new IOException(
                        "Simulated disk failure"));

        // Act and Assert
        mockMvc.perform(
                        multipart("/api/videos")
                                .file(metadata)
                                .file(file)
                )
                .andExpect(status().isInternalServerError())
                .andExpect(jsonPath("$.status").value(500));

        verify(storageService)
                .store(any(InputStream.class), eq("mp4"));

        verifyNoInteractions(videoRepository);
    }








}