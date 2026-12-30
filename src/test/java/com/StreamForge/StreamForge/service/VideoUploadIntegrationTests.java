package com.StreamForge.StreamForge.service;

import com.StreamForge.StreamForge.dto.request.VideoRequest;
import com.StreamForge.StreamForge.dto.response.VideoResponse;
import com.StreamForge.StreamForge.entity.Video;
import com.StreamForge.StreamForge.enums.VideoStatus;
import com.StreamForge.StreamForge.repository.VideoRepository;
import com.StreamForge.StreamForge.storage.LocalStorageService;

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

@SpringBootTest
class VideoUploadIntegrationTests {

    @Autowired
    private VideoRepository videoRepository;

    @Autowired
    private PlatformTransactionManager transactionManager;

    @TempDir
    Path tempDir;

    @Test
    void shouldStoreVideoAndPersistMetadata()
            throws IOException {

        VideoService videoService = new VideoService(
                videoRepository,
                new LocalStorageService(tempDir.toString()),
                transactionManager
        );

        VideoRequest request =
                new VideoRequest("Test Video", "Test description");

        MockMultipartFile file = new MockMultipartFile(
                "file",
                "test.mp4",
                "video/mp4",
                new byte[]{10, 20, 30, 40}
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

            assertEquals(4L, saved.getFileSize());

            assertTrue(Files.exists(
                    tempDir.resolve(saved.getStorageKey())
            ));

        } finally {

            videoRepository.deleteById(response.id());
        }
    }
}