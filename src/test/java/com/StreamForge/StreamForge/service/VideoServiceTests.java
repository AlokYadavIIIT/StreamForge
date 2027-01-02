package com.StreamForge.StreamForge.service;

import com.StreamForge.StreamForge.dto.request.VideoRequest;
import com.StreamForge.StreamForge.dto.response.VideoResponse;
import com.StreamForge.StreamForge.dto.response.VideoPageResponse;

import com.StreamForge.StreamForge.entity.Video;
import com.StreamForge.StreamForge.enums.VideoStatus;

import com.StreamForge.StreamForge.exception.InvalidVideoRequestException;
import com.StreamForge.StreamForge.exception.InvalidVideoException;
import com.StreamForge.StreamForge.exception.StorageException;
import com.StreamForge.StreamForge.exception.VideoNotFoundException;
import com.StreamForge.StreamForge.exception.VideoProcessingConflictException;

import com.StreamForge.StreamForge.repository.VideoRepository;
import com.StreamForge.StreamForge.storage.StorageService;
import com.StreamForge.StreamForge.validation.VideoValidator;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;

import org.mockito.Mock;
import org.mockito.InOrder;
import org.mockito.junit.jupiter.MockitoExtension;

import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.data.domain.*;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.TransactionSystemException;
import org.springframework.transaction.support.AbstractPlatformTransactionManager;
import org.springframework.transaction.support.DefaultTransactionStatus;

import java.io.IOException;
import java.io.InputStream;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

import com.StreamForge.StreamForge.thumbnail.ThumbnailStorageCleanup;

@ExtendWith(MockitoExtension.class)
class VideoServiceTests {

    @Mock
    private VideoRepository videoRepository;

    @Mock
    private StorageService storageService;

    @Mock
    private Runnable commit;

    @Mock
    private Runnable rollback;

    @Mock
    private VideoValidator videoValidator;

    @Mock
    private ThumbnailStorageCleanup thumbnailCleanup;

    private VideoService videoService;

    private static final String KEY =
            "550e8400-e29b-41d4-a716-446655440000.mp4";

    @BeforeEach
    void setUp() {

        videoService = new VideoService(
                videoRepository,
                storageService,
                new TestTransactionManager(commit, rollback),
                videoValidator,
                thumbnailCleanup
        );
    }

    private Video createVideo() {

        Video video = new Video(
                "Java Tutorial",
                "Learn Java",
                "tutorial.mp4",
                KEY
        );

        video.markUploaded(4L);

        return video;
    }

    private MockMultipartFile createFile() {

        return new MockMultipartFile(
                "file",
                "tutorial.mp4",
                "video/mp4",
                new byte[]{1, 2, 3, 4}
        );
    }

    private VideoRequest createRequest() {

        return new VideoRequest(
                "Java Tutorial",
                "Learn Java"
        );
    }

    private static class TestTransactionManager
            extends AbstractPlatformTransactionManager {

        private final Runnable commitAction;
        private final Runnable rollbackAction;

        TestTransactionManager(
                Runnable commitAction,
                Runnable rollbackAction) {

            this.commitAction = commitAction;
            this.rollbackAction = rollbackAction;
        }

        @Override
        protected Object doGetTransaction() {
            return new Object();
        }

        @Override
        protected void doBegin(
                Object transaction,
                TransactionDefinition definition) {
        }

        @Override
        protected void doCommit(
                DefaultTransactionStatus status) {

            commitAction.run();
        }

        @Override
        protected void doRollback(
                DefaultTransactionStatus status) {

            rollbackAction.run();
        }
    }

    // ==========================================
    // UPLOAD TESTS
    // ==========================================

    @Test
    void shouldUploadVideoSuccessfully()
            throws IOException {

        MockMultipartFile file = createFile();

        when(storageService.store(
                any(InputStream.class), eq("mp4")))
                .thenReturn(KEY);

        when(videoRepository.saveAndFlush(any(Video.class)))
                .thenAnswer(invocation ->
                        invocation.getArgument(0));

        VideoResponse response =
                videoService.uploadVideo(createRequest(), file);

        assertNotNull(response.id());
        assertEquals("Java Tutorial", response.title());
        assertEquals("UPLOADED",
                String.valueOf(response.status()));
        assertEquals(Long.valueOf(4), response.fileSize());

        InOrder order = inOrder(
                videoValidator,
                storageService,
                videoRepository,
                commit
        );

        order.verify(videoValidator).validate(file);

        order.verify(storageService)
                .store(any(InputStream.class), eq("mp4"));

        order.verify(videoRepository)
                .saveAndFlush(any(Video.class));

        order.verify(commit).run();

        verify(storageService, never()).delete(KEY);
    }

    @Test
    void shouldRejectEmptyFile() {

        MockMultipartFile emptyFile = new MockMultipartFile(
                "file",
                "empty.mp4",
                "video/mp4",
                new byte[0]
        );

        doThrow(new InvalidVideoException(
                "Video file must not be empty"))
                .when(videoValidator)
                .validate(emptyFile);

        assertThrows(
                InvalidVideoException.class,
                () -> videoService.uploadVideo(
                        createRequest(), emptyFile)
        );

        verify(videoValidator).validate(emptyFile);

        verifyNoInteractions(
                videoRepository,
                storageService
        );
    }

    @Test
    void shouldHandleStorageFailure()
            throws IOException {

        when(storageService.store(
                any(InputStream.class), eq("mp4")))
                .thenThrow(new IOException("Disk failure"));

        assertThrows(
                StorageException.class,
                () -> videoService.uploadVideo(
                        createRequest(), createFile())
        );

        verifyNoInteractions(videoRepository);
    }

    @Test
    void shouldDeleteFileWhenDatabaseTransactionRollsBack()
            throws IOException {

        when(storageService.store(
                any(InputStream.class), eq("mp4")))
                .thenReturn(KEY);

        when(videoRepository.saveAndFlush(any(Video.class)))
                .thenThrow(new DataIntegrityViolationException(
                        "Database failure"));

        assertThrows(
                DataIntegrityViolationException.class,
                () -> videoService.uploadVideo(
                        createRequest(), createFile())
        );

        InOrder order = inOrder(rollback, storageService);

        order.verify(rollback).run();

        order.verify(storageService).delete(KEY);

        verify(commit, never()).run();
    }

    @Test
    void shouldPreserveFileWhenCommitOutcomeIsUnknown()
            throws IOException {

        when(storageService.store(
                any(InputStream.class), eq("mp4")))
                .thenReturn(KEY);

        when(videoRepository.saveAndFlush(any(Video.class)))
                .thenAnswer(invocation ->
                        invocation.getArgument(0));

        doThrow(new TransactionSystemException(
                "Commit failure"))
                .when(commit).run();

        assertThrows(
                TransactionSystemException.class,
                () -> videoService.uploadVideo(
                        createRequest(), createFile())
        );

        verify(storageService, never()).delete(KEY);
    }

    // ==========================================
    // GET VIDEO TESTS
    // ==========================================

    @Test
    void shouldGetVideoById() {

        Video video = createVideo();

        when(videoRepository.findById(video.getId()))
                .thenReturn(Optional.of(video));

        VideoResponse response =
                videoService.getVideoById(video.getId());

        assertEquals(video.getId(), response.id());
        assertEquals("Java Tutorial", response.title());

        verify(videoRepository).findById(video.getId());

        verifyNoInteractions(storageService);
    }

    @Test
    void shouldThrowExceptionWhenVideoNotFound() {

        UUID id = UUID.randomUUID();

        when(videoRepository.findById(id))
                .thenReturn(Optional.empty());

        assertThrows(
                VideoNotFoundException.class,
                () -> videoService.getVideoById(id)
        );
    }

    // ==========================================
    // PAGINATION TESTS
    // ==========================================

    @Test
    void shouldReturnPaginatedVideos() {

        Video video = createVideo();

        Pageable expected = PageRequest.of(
                1,
                2,
                Sort.by(Sort.Direction.DESC, "createdAt")
                        .and(Sort.by(
                                Sort.Direction.ASC, "id"))
        );

        Page<Video> result = new PageImpl<>(
                List.of(video),
                expected,
                3
        );

        when(videoRepository.findAll(expected))
                .thenReturn(result);

        VideoPageResponse response =
                videoService.listVideos(
                        1, 2, "createdAt", "desc");

        assertEquals(1, response.page());
        assertEquals(2, response.size());
        assertEquals(3L, response.totalElements());
        assertEquals(2, response.totalPages());
        assertEquals(1, response.content().size());

        assertFalse(response.hasNext());
        assertTrue(response.hasPrevious());

        verify(videoRepository).findAll(expected);
    }

    @Test
    void shouldRejectInvalidPageSize() {

        assertThrows(
                InvalidVideoRequestException.class,
                () -> videoService.listVideos(
                        0, 1000, "createdAt", "desc")
        );

        verifyNoInteractions(videoRepository);
    }

    // ==========================================
    // UPDATE VIDEO TESTS
    // ==========================================

    @Test
    void shouldUpdateVideoMetadata() {

        Video video = createVideo();

        when(videoRepository.findByIdForUpdate(video.getId()))
                .thenReturn(Optional.of(video));

        VideoRequest request = new VideoRequest(
                "Updated Java Tutorial",
                "Updated description"
        );

        VideoResponse response =
                videoService.updateVideo(
                        video.getId(), request
                );

        assertEquals("Updated Java Tutorial", response.title());
        assertEquals("Updated description", response.description());
        assertEquals(KEY, video.getStorageKey());

        verify(videoRepository)
                .findByIdForUpdate(video.getId());

        verify(videoRepository).flush();

        verifyNoInteractions(storageService);
    }

    @Test
    void shouldUpdateMetadataWithoutChangingProcessingStatus() {

        Video video = createVideo();

        video.markProcessing();

        when(videoRepository.findByIdForUpdate(video.getId()))
                .thenReturn(Optional.of(video));

        VideoRequest request = new VideoRequest(
                "New video title",
                "New description"
        );

        VideoResponse response =
                videoService.updateVideo(
                        video.getId(),
                        request
                );

        assertEquals("New video title", response.title());

        assertEquals(
                "New description",
                response.description()
        );

        assertEquals(
                VideoStatus.PROCESSING,
                video.getStatus()
        );

        assertEquals(KEY, video.getStorageKey());

        verify(videoRepository)
                .findByIdForUpdate(video.getId());

        verify(videoRepository).flush();

        verifyNoInteractions(storageService);
    }

    // ==========================================
    // DELETE VIDEO TESTS
    // ==========================================

    @Test
    void shouldDeleteMetadataBeforeDeletingFile()
            throws IOException {

        Video video = createVideo();

        when(videoRepository.findByIdForUpdate(video.getId()))
                .thenReturn(Optional.of(video));

        videoService.deleteVideo(video.getId());

        InOrder order = inOrder(
                videoRepository,
                commit,
                storageService
        );

        order.verify(videoRepository)
                .findByIdForUpdate(video.getId());

        order.verify(videoRepository).delete(video);

        order.verify(commit).run();

        order.verify(storageService).delete(KEY);
    }

    @Test
    void shouldNotDeleteFileWhenDatabaseDeletionFails()
            throws IOException {

        Video video = createVideo();

        when(videoRepository.findByIdForUpdate(video.getId()))
                .thenReturn(Optional.of(video));

        doThrow(new DataIntegrityViolationException(
                "Deletion failed"))
                .when(videoRepository).delete(video);

        assertThrows(
                DataIntegrityViolationException.class,
                () -> videoService.deleteVideo(video.getId())
        );

        verify(rollback).run();

        verify(storageService, never()).delete(KEY);
    }

    @Test
    void shouldHandleFileCleanupFailureAfterCommit()
            throws IOException {

        Video video = createVideo();

        when(videoRepository.findByIdForUpdate(video.getId()))
                .thenReturn(Optional.of(video));

        doThrow(new IOException("File deletion failed"))
                .when(storageService).delete(KEY);

        assertDoesNotThrow(
                () -> videoService.deleteVideo(video.getId())
        );

        InOrder order = inOrder(
                videoRepository,
                commit,
                storageService
        );

        order.verify(videoRepository).delete(video);

        order.verify(commit).run();

        order.verify(storageService).delete(KEY);
    }

    @Test
    void shouldRejectDeletionWhileVideoIsProcessing() {

        Video video = createVideo();

        video.markProcessing();

        when(videoRepository.findByIdForUpdate(video.getId()))
                .thenReturn(Optional.of(video));

        VideoProcessingConflictException exception =
                assertThrows(
                        VideoProcessingConflictException.class,
                        () -> videoService.deleteVideo(
                                video.getId()
                        )
                );

        assertEquals(
                "Cannot delete a video while it is processing",
                exception.getMessage()
        );

        assertEquals(
                VideoStatus.PROCESSING,
                video.getStatus()
        );

        verify(videoRepository)
                .findByIdForUpdate(video.getId());

        verify(videoRepository, never())
                .delete(any(Video.class));

        verifyNoInteractions(storageService);

        verify(rollback).run();

        verify(commit, never()).run();
    }

    private Video createReadyVideoWithThumbnail() {

        Video video = createVideo();

        video.markProcessing();

        video.markReady(
                video.getId() + "/index.m3u8",
                15000L,
                1920,
                1080,
                "h264",
                true
        );

        assertEquals(VideoStatus.READY, video.getStatus());
        assertNotNull(video.getThumbnailKey());

        return video;
    }

    @Test
    void shouldDeleteThumbnailAfterDatabaseCommit()
            throws IOException {

        Video video = createReadyVideoWithThumbnail();

        when(videoRepository.findByIdForUpdate(video.getId()))
                .thenReturn(Optional.of(video));

        videoService.deleteVideo(video.getId());

        InOrder order = inOrder(
                videoRepository,
                commit,
                storageService,
                thumbnailCleanup
        );

        order.verify(videoRepository)
                .findByIdForUpdate(video.getId());

        order.verify(videoRepository).delete(video);

        order.verify(commit).run();

        order.verify(storageService).delete(KEY);

        order.verify(thumbnailCleanup).delete(
                video.getId(),
                video.getHlsPlaylistKey(),
                video.getThumbnailKey()
        );
    }

    @Test
    void shouldPreserveThumbnailWhenDatabaseDeletionFails() {

        Video video = createReadyVideoWithThumbnail();

        when(videoRepository.findByIdForUpdate(video.getId()))
                .thenReturn(Optional.of(video));

        doThrow(new DataIntegrityViolationException(
                "Database deletion failed"
        )).when(videoRepository).delete(video);

        assertThrows(
                DataIntegrityViolationException.class,
                () -> videoService.deleteVideo(video.getId())
        );

        verify(rollback).run();

        verify(commit, never()).run();

        verifyNoInteractions(storageService, thumbnailCleanup);
    }

    @Test
    void shouldHandleThumbnailCleanupFailureAfterCommit()
            throws IOException {

        Video video = createReadyVideoWithThumbnail();

        when(videoRepository.findByIdForUpdate(video.getId()))
                .thenReturn(Optional.of(video));

        doThrow(new IOException("Thumbnail deletion failed"))
                .when(thumbnailCleanup)
                .delete(
                        video.getId(),
                        video.getHlsPlaylistKey(),
                        video.getThumbnailKey()
                );

        assertDoesNotThrow(
                () -> videoService.deleteVideo(video.getId())
        );

        verify(commit).run();

        verify(storageService).delete(KEY);

        verify(thumbnailCleanup).delete(
                video.getId(),
                video.getHlsPlaylistKey(),
                video.getThumbnailKey()
        );
    }

    @Test
    void shouldAttemptThumbnailCleanupWhenOriginalDeletionFails()
            throws IOException {

        Video video = createReadyVideoWithThumbnail();

        when(videoRepository.findByIdForUpdate(video.getId()))
                .thenReturn(Optional.of(video));

        doThrow(new IOException("Original file deletion failed"))
                .when(storageService).delete(KEY);

        assertDoesNotThrow(
                () -> videoService.deleteVideo(video.getId())
        );

        verify(commit).run();

        verify(thumbnailCleanup).delete(
                video.getId(),
                video.getHlsPlaylistKey(),
                video.getThumbnailKey()
        );
    }

    @Test
    void shouldSkipThumbnailCleanupWhenNoThumbnailExists()
            throws IOException {

        Video video = createVideo();

        when(videoRepository.findByIdForUpdate(video.getId()))
                .thenReturn(Optional.of(video));

        videoService.deleteVideo(video.getId());

        verify(commit).run();

        verify(storageService).delete(KEY);

        verifyNoInteractions(thumbnailCleanup);
    }


}