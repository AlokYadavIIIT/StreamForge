package com.StreamForge.StreamForge.service;

import org.springframework.stereotype.Service;
import org.springframework.beans.factory.annotation.Value;

import com.StreamForge.StreamForge.exception.InvalidVideoRequestException;
import com.StreamForge.StreamForge.exception.StorageException;
import com.StreamForge.StreamForge.exception.HlsFileNotFoundException;
import com.StreamForge.StreamForge.exception.VideoNotFoundException;
import com.StreamForge.StreamForge.exception.VideoNotReadyException;

import com.StreamForge.StreamForge.repository.VideoRepository;
import com.StreamForge.StreamForge.entity.Video;
import com.StreamForge.StreamForge.enums.VideoStatus;

import org.springframework.core.io.Resource;
import org.springframework.core.io.UrlResource;

import java.nio.file.Path;
import java.nio.file.Files;
import java.nio.file.NoSuchFileException;
import java.io.IOException;
import java.net.MalformedURLException;
import java.util.UUID;
import java.util.Objects;
import java.util.regex.Pattern;

import com.StreamForge.StreamForge.exception.ThumbnailNotFoundException;

@Service
public class HlsService {

    private final Path rootLocation;
    private final VideoRepository videoRepository;

    private static final Pattern SEGMENT_PATTERN =
            Pattern.compile("segment_[0-9]{3,}\\.ts");

    private static final Pattern RENDITION_PATTERN =
            Pattern.compile("[1-9][0-9]{0,3}p");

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

    private void validateRendition(String rendition) {

        if (rendition == null
                || !RENDITION_PATTERN.matcher(rendition).matches()) {

            throw new InvalidVideoRequestException(
                    "Invalid HLS rendition"
            );
        }

        int height = Integer.parseInt(
                rendition.substring(0, rendition.length() - 1)
        );

        boolean standardRendition =
                height == 360
                        || height == 480
                        || height == 720
                        || height == 1080;

        boolean fallbackRendition =
                height >= 2
                        && height < 360
                        && height % 2 == 0;

        if (!standardRendition && !fallbackRendition) {

            throw new InvalidVideoRequestException(
                    "Invalid HLS rendition"
            );
        }
    }

    public Resource loadThumbnail(UUID videoId) {

        Video video = validateVideoReady(videoId);

        String thumbnailKey = video.getThumbnailKey();

        String playlistKey = video.getHlsPlaylistKey();

        if (thumbnailKey == null) {

            throw new ThumbnailNotFoundException(
                    "Thumbnail is not available"
            );
        }

        String suffix = "/index.m3u8";

        if (playlistKey == null
                || !playlistKey.endsWith(suffix)) {

            throw new StorageException(
                    "Invalid stored thumbnail location"
            );
        }

        String expectedThumbnailKey = playlistKey.substring(
                0,
                playlistKey.length() - suffix.length()
        ) + "/thumbnail.jpg";

        if (!expectedThumbnailKey.equals(thumbnailKey)) {

            throw new StorageException(
                    "Thumbnail does not belong to published attempt"
            );
        }

        try {

            Path filePath = resolveFile(
                    videoId,
                    playlistKey,
                    null,
                    "thumbnail.jpg"
            );

            if (Files.size(filePath) == 0) {

                throw new ThumbnailNotFoundException(
                        "Thumbnail is empty"
                );
            }

            return new UrlResource(filePath.toUri());

        } catch (HlsFileNotFoundException e) {

            throw new ThumbnailNotFoundException(
                    "Thumbnail file was not found"
            );

        } catch (IOException e) {

            throw new StorageException(
                    "Unable to access thumbnail", e
            );
        }
    }

    private void validateSegmentName(String segmentName) {

        if (segmentName == null
                || !SEGMENT_PATTERN.matcher(segmentName).matches()) {

            throw new InvalidVideoRequestException(
                    "Invalid video segment name"
            );
        }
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

        boolean isThumbnail =
                "thumbnail.jpg".equals(filename);

        if (!isPlaylist && !isSegment && !isThumbnail) {

            throw new InvalidVideoRequestException(
                    "Invalid HLS filename"
            );
        }
    }

    private Path resolveFile(
            UUID videoId,
            String key,
            String rendition,
            String filename
    ) {

        validateFilename(filename);

        Path videoDirectory = resolveVideoDirectory(videoId);

        String prefix = videoId + "/";
        String suffix = "/index.m3u8";

        Path publishedDirectory = videoDirectory;

        // Preserve legacy flat HLS output compatibility.

        if (key != null
                && !key.equals(prefix + "index.m3u8")) {

            if (!key.startsWith(prefix)
                    || !key.endsWith(suffix)
                    || key.length() != prefix.length()
                    + 36 + suffix.length()) {

                throw new InvalidVideoRequestException(
                        "Invalid stored HLS key"
                );
            }

            String attempt = key.substring(
                    prefix.length(),
                    prefix.length() + 36
            );

            try {

                if (!UUID.fromString(attempt)
                        .toString().equals(attempt)) {

                    throw new IllegalArgumentException();
                }

            } catch (IllegalArgumentException ex) {

                throw new InvalidVideoRequestException(
                        "Invalid HLS attempt ID"
                );
            }

            publishedDirectory =
                    videoDirectory.resolve(attempt);
        }

        Path directory = publishedDirectory;

        // Resolve resolution-specific output when requested.

        if (rendition != null) {

            validateRendition(rendition);

            directory = publishedDirectory
                    .resolve(rendition)
                    .normalize();
        }

        Path filePath = directory
                .resolve(filename)
                .normalize();

        if (!directory.startsWith(publishedDirectory)
                || !filePath.startsWith(directory)) {

            throw new InvalidVideoRequestException(
                    "Invalid HLS file path"
            );
        }

        try {

            Path realRoot = rootLocation.toRealPath();

            Path expected = realRoot.resolve(
                    rootLocation.relativize(filePath)
            );

            // Protect every directory level.

            if (Files.isSymbolicLink(videoDirectory)
                    || Files.isSymbolicLink(publishedDirectory)
                    || Files.isSymbolicLink(directory)
                    || Files.isSymbolicLink(filePath)) {

                throw new InvalidVideoRequestException(
                        "Invalid HLS file location"
                );
            }

            Path realFilePath = filePath.toRealPath();

            if (!realFilePath.equals(expected)) {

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
            String rendition,
            String filename
    ) {

        Video video = validateVideoReady(videoId);

        Path filePath = resolveFile(
                videoId,
                video.getHlsPlaylistKey(),
                rendition,
                filename
        );

        try {

            return new UrlResource(filePath.toUri());

        } catch (MalformedURLException e) {

            throw new StorageException(
                    "Unable to create HLS resource", e
            );
        }
    }

    // Master playlist or legacy media playlist.

    public Resource loadPlaylist(UUID videoId) {

        return loadResource(
                videoId,
                null,
                "index.m3u8"
        );
    }

    // Legacy flat segment delivery.

    public Resource loadSegment(
            UUID videoId,
            String segmentName
    ) {

        validateSegmentName(segmentName);

        return loadResource(
                videoId,
                null,
                segmentName
        );
    }

    // Adaptive rendition playlist.

    public Resource loadRenditionPlaylist(
            UUID videoId,
            String rendition
    ) {

        validateRendition(rendition);

        return loadResource(
                videoId,
                rendition,
                "index.m3u8"
        );
    }

    // Adaptive rendition segment.

    public Resource loadRenditionSegment(
            UUID videoId,
            String rendition,
            String segmentName
    ) {

        validateRendition(rendition);
        validateSegmentName(segmentName);

        return loadResource(
                videoId,
                rendition,
                segmentName
        );
    }

    private Video validateVideoReady(UUID videoId) {

        Video video = videoRepository.findById(videoId)
                .orElseThrow(
                        () -> new VideoNotFoundException(videoId)
                );

        if (video.getStatus() != VideoStatus.READY) {

            throw new VideoNotReadyException(
                    "Video is not ready for playback"
            );
        }

        return video;
    }
}