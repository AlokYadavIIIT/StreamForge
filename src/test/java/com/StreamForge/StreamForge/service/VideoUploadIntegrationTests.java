package com.StreamForge.StreamForge.service;

import com.StreamForge.StreamForge.dto.request.VideoRequest;
import com.StreamForge.StreamForge.dto.response.VideoResponse;
import com.StreamForge.StreamForge.entity.Video;
import com.StreamForge.StreamForge.enums.VideoStatus;
import com.StreamForge.StreamForge.repository.VideoRepository;
import com.StreamForge.StreamForge.storage.LocalStorageService;
import com.StreamForge.StreamForge.validation.VideoValidator;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.transaction.PlatformTransactionManager;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.mock;

import com.StreamForge.StreamForge.thumbnail.ThumbnailStorageCleanup;

@SpringBootTest
class VideoUploadIntegrationTests {

    @Autowired
    private VideoRepository videoRepository;

    @Autowired
    private PlatformTransactionManager transactionManager;

    @Autowired
    private VideoValidator videoValidator;

    @TempDir
    Path tempDir;

    @Test
    void shouldStoreVideoAndPersistMetadata()
            throws IOException {

        VideoService videoService = new VideoService(
                videoRepository,
                new LocalStorageService(tempDir.toString()),
                transactionManager,
                videoValidator,
                mock(ThumbnailStorageCleanup.class)
        );

        VideoRequest request = new VideoRequest(
                "Test Video",
                "Test description"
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
                "test.mp4",
                "video/mp4",
                mp4Header
        );

        VideoResponse response =
                videoService.uploadVideo(request, file);

        try {

            Video saved = videoRepository
                    .findById(response.id())
                    .orElseThrow();

            assertEquals("Test Video", saved.getTitle());

            assertEquals(
                    VideoStatus.UPLOADED,
                    saved.getStatus()
            );

            assertEquals(
                    Long.valueOf(mp4Header.length),
                    saved.getFileSize()
            );

            Path storedFile =
                    tempDir.resolve(saved.getStorageKey());

            assertTrue(Files.isRegularFile(storedFile));

            assertArrayEquals(
                    mp4Header,
                    Files.readAllBytes(storedFile)
            );

        } finally {

            videoRepository.deleteById(response.id());
        }
    }
}