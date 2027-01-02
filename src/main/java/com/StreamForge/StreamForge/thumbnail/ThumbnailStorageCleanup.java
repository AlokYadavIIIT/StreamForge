package com.StreamForge.StreamForge.thumbnail;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.LinkOption;
import java.util.UUID;

@Service
public class ThumbnailStorageCleanup {

    private final Path root;

    public ThumbnailStorageCleanup(
            @Value("${app.hls.location}")
            String location
    ) {

        this.root = Path.of(location)
                .toAbsolutePath()
                .normalize();
    }

    public void delete(
            UUID videoId,
            String playlistKey,
            String thumbnailKey
    ) throws IOException {

        if (thumbnailKey == null) {
            return;
        }

        if (videoId == null || playlistKey == null) {

            throw new IOException(
                    "Invalid thumbnail storage information"
            );
        }

        Path videoDirectory =
                root.resolve(videoId.toString());

        Path publishedDirectory = videoDirectory;

        String prefix = videoId + "/";

        String suffix = "/index.m3u8";

        // Resolve the published processing attempt.

        if (!playlistKey.equals(prefix + "index.m3u8")) {

            if (!playlistKey.startsWith(prefix)
                    || !playlistKey.endsWith(suffix)
                    || playlistKey.length() != prefix.length()
                    + 36 + suffix.length()) {

                throw new IOException(
                        "Invalid published playlist key"
                );
            }

            String attempt = playlistKey.substring(
                    prefix.length(),
                    prefix.length() + 36
            );

            try {

                UUID attemptId = UUID.fromString(attempt);

                if (!attemptId.toString().equals(attempt)) {
                    throw new IllegalArgumentException();
                }

                publishedDirectory =
                        videoDirectory.resolve(attempt);

            } catch (IllegalArgumentException e) {

                throw new IOException(
                        "Invalid processing attempt ID", e
                );
            }
        }

        String expectedThumbnailKey = playlistKey.substring(
                0,
                playlistKey.length() - suffix.length()
        ) + "/thumbnail.jpg";

        // Ensure both keys belong to the same attempt.

        if (!expectedThumbnailKey.equals(thumbnailKey)) {

            throw new IOException(
                    "Thumbnail does not belong to published attempt"
            );
        }

        Path thumbnail = publishedDirectory
                .resolve("thumbnail.jpg")
                .normalize();

        if (!thumbnail.startsWith(videoDirectory)
                || !thumbnail.startsWith(root)) {

            throw new IOException(
                    "Invalid thumbnail path"
            );
        }

        // Reject symbolic links.

        if (Files.isSymbolicLink(root)
                || Files.isSymbolicLink(videoDirectory)
                || Files.isSymbolicLink(publishedDirectory)
                || Files.isSymbolicLink(thumbnail)) {

            throw new IOException(
                    "Unsafe thumbnail storage location"
            );
        }

        // Already deleted or unavailable: no work required.

        if (Files.notExists(
                thumbnail,
                LinkOption.NOFOLLOW_LINKS
        )) {

            return;
        }

        Path expected = root.toRealPath()
                .resolve(root.relativize(thumbnail))
                .normalize();

        Path realThumbnail = thumbnail.toRealPath();

        if (!realThumbnail.equals(expected)
                || !Files.isRegularFile(
                realThumbnail,
                LinkOption.NOFOLLOW_LINKS
        )) {

            throw new IOException(
                    "Invalid thumbnail file location"
            );
        }

        Files.deleteIfExists(realThumbnail);
    }
}