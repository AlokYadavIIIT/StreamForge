package com.StreamForge.StreamForge.service;

import com.StreamForge.StreamForge.repository.VideoRepository;
import com.StreamForge.StreamForge.storage.StorageService;
import com.StreamForge.StreamForge.validation.VideoValidator;

import com.StreamForge.StreamForge.dto.request.VideoRequest;
import com.StreamForge.StreamForge.dto.response.VideoResponse;
import com.StreamForge.StreamForge.dto.response.VideoPageResponse;

import com.StreamForge.StreamForge.entity.Video;
import com.StreamForge.StreamForge.mapper.VideoMapper;

import com.StreamForge.StreamForge.exception.StorageException;
import com.StreamForge.StreamForge.exception.VideoNotFoundException;
import com.StreamForge.StreamForge.exception.InvalidVideoRequestException;

import org.springframework.stereotype.Service;
import org.springframework.web.multipart.MultipartFile;

import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Pageable;
import org.springframework.data.domain.Sort;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.IOException;
import java.io.InputStream;
import java.util.UUID;
import java.util.Set;

import com.StreamForge.StreamForge.enums.VideoStatus;
import com.StreamForge.StreamForge.exception.VideoProcessingConflictException;

import com.StreamForge.StreamForge.thumbnail.ThumbnailStorageCleanup;

@Service
public class VideoService {

    private final VideoRepository videoRepository;
    private final StorageService storageService;
    private final VideoValidator videoValidator;
    private final TransactionTemplate transactionTemplate;

    private final ThumbnailStorageCleanup thumbnailCleanup;

    private static final Logger log =
            LoggerFactory.getLogger(VideoService.class);

    private static final Set<String> allowedSortFields = Set.of(
            "id",
            "title",
            "createdAt",
            "updatedAt",
            "fileSize",
            "status"
    );

    private record DeletionFiles(
            String storageKey,
            String playlistKey,
            String thumbnailKey
    ) {
    }

    public VideoService(
            VideoRepository videoRepository,
            StorageService storageService,
            PlatformTransactionManager transactionManager,
            VideoValidator videoValidator,
            ThumbnailStorageCleanup thumbnailCleanup
    ) {

        this.videoRepository = videoRepository;
        this.storageService = storageService;
        this.videoValidator = videoValidator;
        this.thumbnailCleanup = thumbnailCleanup;

        this.transactionTemplate =
                new TransactionTemplate(transactionManager);

        this.transactionTemplate.setPropagationBehavior(
                TransactionDefinition.PROPAGATION_REQUIRES_NEW
        );
    }

    private String validateFile(MultipartFile file) {

        videoValidator.validate(file);

        String filename = file.getOriginalFilename();

        filename = filename.replace('\\', '/');

        return filename.substring(
                filename.lastIndexOf('/') + 1
        );
    }

    private Video prepareUploadedVideo(
            VideoRequest request,
            MultipartFile file
    ) {

        if (request == null) {
            throw new IllegalArgumentException(
                    "Video metadata is required"
            );
        }

        String originalFilename = validateFile(file);
        long fileSize = file.getSize();

        String storageKey = null;

        try (InputStream inputStream = file.getInputStream()) {

            storageKey = storageService.store(
                    inputStream,
                    "mp4"
            );

        } catch (IOException e) {

            if (storageKey != null) {
                try {
                    storageService.delete(storageKey);
                } catch (IOException cleanupError) {
                    e.addSuppressed(cleanupError);
                }
            }

            throw new StorageException(
                    "Failed to store video", e
            );
        }

        Video video = new Video(
                request.title(),
                request.description(),
                originalFilename,
                storageKey
        );

        video.markUploaded(fileSize);

        return video;
    }

    private void deleteAfterRollback(String storageKey) {

        try {

            storageService.delete(storageKey);

        } catch (IOException e) {

            log.error(
                    "Failed to clean up orphaned file: {}",
                    storageKey,
                    e
            );
        }
    }

    public VideoResponse uploadVideo(
            VideoRequest request,
            MultipartFile file
    ) {

        Video video = prepareUploadedVideo(request, file);

        String storageKey = video.getStorageKey();

        Video savedVideo;

        try {

            savedVideo = transactionTemplate.execute(status -> {

                TransactionSynchronizationManager
                        .registerSynchronization(
                                new TransactionSynchronization() {

                                    @Override
                                    public void afterCompletion(
                                            int completionStatus
                                    ) {

                                        if (completionStatus == STATUS_ROLLED_BACK) {

                                            deleteAfterRollback(storageKey);

                                        } else if (completionStatus == STATUS_UNKNOWN) {

                                            log.warn(
                                                    "Unknown transaction outcome for file: {}",
                                                    storageKey
                                            );
                                        }
                                    }
                                });

                return videoRepository.saveAndFlush(video);
            });

        } catch (RuntimeException e) {

            log.error(
                    "Video persistence failed for key: {}",
                    storageKey,
                    e
            );

            throw e;
        }

        return VideoMapper.toResponse(savedVideo);
    }

    public VideoPageResponse listVideos(
            int page,
            int size,
            String sortBy,
            String direction
    ) {

        if (page < 0) {
            throw new InvalidVideoRequestException(
                    "Page number cannot be negative"
            );
        }

        if (size <= 0) {
            throw new InvalidVideoRequestException(
                    "Page size must be greater than zero"
            );
        }

        if (size > 100) {
            throw new InvalidVideoRequestException(
                    "Page size cannot exceed 100"
            );
        }

        if (!allowedSortFields.contains(sortBy)) {
            throw new InvalidVideoRequestException(
                    "Invalid sorting field: " + sortBy
            );
        }

        if (!"asc".equalsIgnoreCase(direction)
                && !"desc".equalsIgnoreCase(direction)) {

            throw new InvalidVideoRequestException(
                    "Sort direction must be asc or desc"
            );
        }

        Sort.Direction sortDirection =
                Sort.Direction.fromString(direction);

        Sort sort = Sort.by(sortDirection, sortBy)
                .and(Sort.by(Sort.Direction.ASC, "id"));

        Pageable pageable = PageRequest.of(page, size, sort);

        Page<VideoResponse> videoPage = videoRepository
                .findAll(pageable)
                .map(VideoMapper::toResponse);

        return new VideoPageResponse(
                videoPage.getContent(),
                videoPage.getNumber(),
                videoPage.getSize(),
                videoPage.getTotalElements(),
                videoPage.getTotalPages(),
                videoPage.hasNext(),
                videoPage.hasPrevious()
        );
    }

    public VideoResponse getVideoById(UUID id) {

        Video video = videoRepository.findById(id)
                .orElseThrow(() -> new VideoNotFoundException(id));

        return VideoMapper.toResponse(video);
    }

    @Transactional
    public VideoResponse updateVideo(
            UUID id,
            VideoRequest request
    ) {

        Video video = videoRepository.findByIdForUpdate(id)
                .orElseThrow(() -> new VideoNotFoundException(id));

        video.updateMetadata(
                request.title(),
                request.description()
        );

        videoRepository.flush();

        return VideoMapper.toResponse(video);
    }

    public void deleteVideo(UUID id) {

        DeletionFiles files =
                transactionTemplate.execute(status -> {

                    Video video = videoRepository
                            .findByIdForUpdate(id)
                            .orElseThrow(
                                    () -> new VideoNotFoundException(id)
                            );

                    if (video.getStatus() == VideoStatus.PROCESSING) {

                        throw new VideoProcessingConflictException(
                                "Cannot delete a video while it is processing"
                        );
                    }

                    DeletionFiles deletionFiles = new DeletionFiles(
                            video.getStorageKey(),
                            video.getHlsPlaylistKey(),
                            video.getThumbnailKey()
                    );

                    videoRepository.delete(video);

                    return deletionFiles;
                });

        // Delete the original MP4 after the transaction commits.

        try {

            storageService.delete(files.storageKey());

        } catch (IOException | RuntimeException e) {

            log.error(
                    "Video metadata deleted but original file cleanup failed: {}",
                    files.storageKey(),
                    e
            );
        }

        // Delete the published thumbnail independently.

        if (files.thumbnailKey() != null) {

            try {

                thumbnailCleanup.delete(
                        id,
                        files.playlistKey(),
                        files.thumbnailKey()
                );

            } catch (IOException | RuntimeException e) {

                log.error(
                        "Video metadata deleted but thumbnail cleanup failed: {}",
                        files.thumbnailKey(),
                        e
                );
            }
        }
    }


}