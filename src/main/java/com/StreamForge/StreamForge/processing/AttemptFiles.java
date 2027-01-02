package com.StreamForge.StreamForge.processing;

import java.io.IOException;
import java.nio.file.*;
import java.nio.file.attribute.BasicFileAttributes;
import java.time.Instant;
import java.util.UUID;
import java.util.regex.Pattern;

import static java.nio.file.LinkOption.NOFOLLOW_LINKS;

final class AttemptFiles {

    // Allowed files inside a processing attempt directory.

    private static final Pattern OUTPUT = Pattern.compile(
            "index\\.m3u8"
                    + "|segment_[0-9]{3,}\\.ts"
                    + "|ffmpeg\\.log"
                    + "|thumbnail\\.jpg"
                    + "|thumbnail\\.part\\.jpg"
                    + "|thumbnail\\.log"
    );

    // Allowed files inside a rendition directory.

    private static final Pattern RENDITION_OUTPUT = Pattern.compile(
            "index\\.m3u8|segment_[0-9]{3,}\\.ts"
    );

    private static final Pattern RENDITION = Pattern.compile(
            "[1-9][0-9]{0,3}p"
    );

    private final Path root;

    AttemptFiles(Path root) {

        this.root = root.toAbsolutePath().normalize();
    }

    static UUID id(Path path) {

        String name = path.getFileName().toString();

        try {

            UUID uuid = UUID.fromString(name);

            return uuid.toString().equals(name)
                    ? uuid : null;

        } catch (IllegalArgumentException ignored) {

            return null;
        }
    }

    static boolean plainDirectory(Path path)
            throws IOException {

        BasicFileAttributes a = Files.readAttributes(
                path,
                BasicFileAttributes.class,
                NOFOLLOW_LINKS
        );

        return a.isDirectory()
                && !a.isSymbolicLink()
                && !a.isOther()
                && path.toRealPath().equals(path);
    }

    // Protect the successfully published processing attempt.

    static boolean protectedKey(
            UUID video,
            UUID attempt,
            String key
    ) {

        if (key == null
                || key.equals(video + "/index.m3u8")) {

            return false;
        }

        String[] parts = key.split("/", -1);

        if (parts.length != 3
                || !parts[0].equals(video.toString())
                || !parts[2].equals("index.m3u8")) {

            return true;
        }

        try {

            UUID published = UUID.fromString(parts[1]);

            return !published.toString().equals(parts[1])
                    || published.equals(attempt);

        } catch (IllegalArgumentException invalid) {

            return true;
        }
    }

    private boolean isRenditionDirectory(Path path) {

        String name = path.getFileName().toString();

        if (!RENDITION.matcher(name).matches()) {
            return false;
        }

        int height = Integer.parseInt(
                name.substring(0, name.length() - 1)
        );

        return height == 360
                || height == 480
                || height == 720
                || height == 1080
                || (height >= 2
                && height < 360
                && height % 2 == 0);
    }

    private boolean oldDirectory(
            Path directory,
            Instant cutoff
    ) throws IOException {

        return plainDirectory(directory)
                && Files.getLastModifiedTime(
                directory,
                NOFOLLOW_LINKS
        ).toInstant().isBefore(cutoff);
    }

    // Verify all attempt contents before allowing deletion.

    boolean eligible(
            UUID video,
            UUID attempt,
            Instant cutoff
    ) throws IOException {

        Path parent = root.resolve(video.toString());

        Path directory = parent.resolve(attempt.toString());

        if (!plainDirectory(root)
                || !plainDirectory(parent)
                || !oldDirectory(directory, cutoff)) {

            return false;
        }

        try (var entries =
                     Files.newDirectoryStream(directory)) {

            for (Path entry : entries) {

                if (isRenditionDirectory(entry)) {

                    if (!eligibleRendition(entry, cutoff)) {
                        return false;
                    }

                } else if (!oldOutput(
                        entry,
                        cutoff,
                        OUTPUT
                )) {

                    return false;
                }
            }
        }

        return true;
    }

    // Verify files inside a recognized rendition directory.

    private boolean eligibleRendition(
            Path directory,
            Instant cutoff
    ) throws IOException {

        if (!oldDirectory(directory, cutoff)) {
            return false;
        }

        try (var entries =
                     Files.newDirectoryStream(directory)) {

            for (Path file : entries) {

                if (!oldOutput(
                        file,
                        cutoff,
                        RENDITION_OUTPUT
                )) {

                    return false;
                }
            }
        }

        return true;
    }

    // Validate filename, file type, location and retention period.

    private boolean oldOutput(
            Path file,
            Instant cutoff,
            Pattern allowedPattern
    ) throws IOException {

        if (!allowedPattern.matcher(
                file.getFileName().toString()
        ).matches()) {

            return false;
        }

        BasicFileAttributes a = Files.readAttributes(
                file,
                BasicFileAttributes.class,
                NOFOLLOW_LINKS
        );

        return a.isRegularFile()
                && !a.isSymbolicLink()
                && !a.isOther()
                && a.lastModifiedTime()
                .toInstant()
                .isBefore(cutoff)
                && file.toRealPath().equals(file);
    }

    // Remove an abandoned attempt after database ownership checks.

    boolean remove(
            UUID video,
            UUID attempt,
            Instant cutoff
    ) throws IOException {

        if (!eligible(video, attempt, cutoff)) {
            return false;
        }

        Path parent = root.resolve(video.toString());

        Path directory = parent.resolve(attempt.toString());

        try (var entries =
                     Files.newDirectoryStream(directory)) {

            for (Path entry : entries) {

                if (!plainDirectory(root)
                        || !plainDirectory(parent)
                        || !plainDirectory(directory)) {

                    return false;
                }

                if (isRenditionDirectory(entry)) {

                    if (!removeRendition(entry, cutoff)) {
                        return false;
                    }

                } else {

                    if (!oldOutput(
                            entry,
                            cutoff,
                            OUTPUT
                    )) {

                        return false;
                    }

                    Files.delete(entry);
                }
            }
        }

        if (!plainDirectory(directory)) {
            return false;
        }

        Files.delete(directory);

        return true;
    }

    // Delete only allowed files inside a rendition directory.

    private boolean removeRendition(
            Path directory,
            Instant cutoff
    ) throws IOException {

        if (!eligibleRendition(directory, cutoff)) {
            return false;
        }

        try (var entries =
                     Files.newDirectoryStream(directory)) {

            for (Path file : entries) {

                if (!plainDirectory(directory)
                        || !oldOutput(
                        file,
                        cutoff,
                        RENDITION_OUTPUT
                )) {

                    return false;
                }

                Files.delete(file);
            }
        }

        if (!plainDirectory(directory)) {
            return false;
        }

        Files.delete(directory);

        return true;
    }
}