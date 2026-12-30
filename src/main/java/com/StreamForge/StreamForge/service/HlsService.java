package com.StreamForge.StreamForge.service;

import org.springframework.stereotype.Service;
import org.springframework.beans.factory.annotation.Value;

import com.StreamForge.StreamForge.exception.InvalidVideoRequestException;

import java.nio.file.Path;
import java.nio.file.Files;
import java.io.IOException;
import java.util.UUID;
import java.util.Objects;
import java.util.regex.Pattern;
import java.nio.file.NoSuchFileException;

import com.StreamForge.StreamForge.exception.StorageException;
import com.StreamForge.StreamForge.exception.HlsFileNotFoundException;
import org.springframework.core.io.Resource;
import org.springframework.core.io.UrlResource;

import java.net.MalformedURLException;
import com.StreamForge.StreamForge.repository.VideoRepository;
import com.StreamForge.StreamForge.entity.Video;
import com.StreamForge.StreamForge.enums.VideoStatus;
import com.StreamForge.StreamForge.exception.VideoNotFoundException;
import com.StreamForge.StreamForge.exception.VideoNotReadyException;

@Service
public class HlsService {

    private final Path rootLocation;
    private final VideoRepository videoRepository;

    private static final Pattern SEGMENT_PATTERN =
            Pattern.compile("segment_[0-9]{3,}\\.ts");

    public HlsService(
            @Value("${app.hls.location}") String location,
            VideoRepository videoRepository
    ) throws IOException {

        this.videoRepository = videoRepository;

        this.rootLocation = Path.of(location)
                .toAbsolutePath()
                .normalize();

        Files.createDirectories(rootLocation);
    }

    private Path resolveVideoDirectory(UUID videoId) {

        Objects.requireNonNull(
                videoId,
                "Video ID is required"
        );

        return rootLocation.resolve(videoId.toString())
                .normalize();
    }

    private void validateFilename(String filename) {

        if (filename == null) {
            throw new InvalidVideoRequestException(
                    "Filename is required"
            );
        }

        boolean isPlaylist =
                "index.m3u8".equals(filename);

        boolean isSegment =
                SEGMENT_PATTERN.matcher(filename).matches();

        if (!isPlaylist && !isSegment) {
            throw new InvalidVideoRequestException(
                    "Invalid HLS filename"
            );
        }
    }

    private Path resolveFile(UUID videoId, String filename) {

        validateFilename(filename);

        Path videoDirectory = resolveVideoDirectory(videoId);

        Path filePath = videoDirectory.resolve(filename)
                .normalize();

        if (!filePath.startsWith(videoDirectory)) {
            throw new InvalidVideoRequestException(
                    "Invalid HLS file path"
            );
        }

        try {

            Path realRoot = rootLocation.toRealPath();

            Path realVideoDirectory = videoDirectory.toRealPath();

            Path realFilePath = filePath.toRealPath();

            if (!realVideoDirectory.equals(
                    realRoot.resolve(videoId.toString()))
                    || !realFilePath.getParent().equals(realVideoDirectory)) {

                throw new InvalidVideoRequestException(
                        "Invalid HLS file location"
                );
            }

            if (!Files.isRegularFile(realFilePath)) {
                throw new HlsFileNotFoundException(
                        "HLS file not found"
                );
            }

            if (!Files.isReadable(realFilePath)) {
                throw new StorageException(
                        "HLS file is not readable"
                );
            }

            return realFilePath;

        } catch (NoSuchFileException e) {

            throw new HlsFileNotFoundException(
                    "HLS file not found"
            );

        } catch (IOException e) {

            throw new StorageException(
                    "Unable to access HLS file", e
            );
        }
    }

    private Resource loadResource(
            UUID videoId,
            String filename
    ) {

        validateVideoReady(videoId);

        Path filePath = resolveFile(videoId, filename);

        try {

            return new UrlResource(filePath.toUri());

        } catch (MalformedURLException e) {

            throw new StorageException(
                    "Unable to create HLS resource", e
            );
        }
    }

    public Resource loadPlaylist(UUID videoId) {

        return loadResource(videoId, "index.m3u8");
    }

    public Resource loadSegment(
            UUID videoId,
            String segmentName
    ) {

        if (segmentName == null ||
                !SEGMENT_PATTERN.matcher(segmentName).matches()) {

            throw new InvalidVideoRequestException(
                    "Invalid video segment name"
            );
        }

        return loadResource(videoId, segmentName);
    }

    private void validateVideoReady(UUID videoId) {

        Video video = videoRepository.findById(videoId)
                .orElseThrow(
                        () -> new VideoNotFoundException(videoId)
                );

        if (video.getStatus() != VideoStatus.READY) {

            throw new VideoNotReadyException(
                    "Video is not ready for playback"
            );
        }
    }
}