package com.StreamForge.StreamForge.processing;

import java.io.IOException;
import java.nio.file.*;
import java.nio.file.attribute.BasicFileAttributes;
import java.time.Instant;
import java.util.UUID;
import java.util.regex.Pattern;
import static java.nio.file.LinkOption.NOFOLLOW_LINKS;

final class AttemptFiles {
    private static final Pattern OUTPUT = Pattern.compile(
            "index\\.m3u8|segment_[0-9]{3,}\\.ts|ffmpeg\\.log");
    private final Path root;

    AttemptFiles(Path root) {
        this.root = root.toAbsolutePath().normalize();
    }

    static UUID id(Path path) {
        String name = path.getFileName().toString();
        try {
            UUID uuid = UUID.fromString(name);
            return uuid.toString().equals(name) ? uuid : null;
        } catch (IllegalArgumentException ignored) {
            return null;
        }
    }

    static boolean plainDirectory(Path path) throws IOException {
        BasicFileAttributes a = Files.readAttributes(path, BasicFileAttributes.class, NOFOLLOW_LINKS);
        return a.isDirectory() && !a.isSymbolicLink() && !a.isOther()
                && path.toRealPath().equals(path);
    }

    static boolean protectedKey(UUID video, UUID attempt, String key) {
        if (key == null || key.equals(video + "/index.m3u8")) return false;
        String[] parts = key.split("/", -1);
        if (parts.length != 3 || !parts[0].equals(video.toString())
                || !parts[2].equals("index.m3u8")) return true;
        try {
            UUID published = UUID.fromString(parts[1]);
            return !published.toString().equals(parts[1]) || published.equals(attempt);
        } catch (IllegalArgumentException invalid) {
            return true;
        }
    }

    boolean eligible(UUID video, UUID attempt, Instant cutoff) throws IOException {
        Path parent = root.resolve(video.toString());
        Path dir = parent.resolve(attempt.toString());
        if (!plainDirectory(root) || !plainDirectory(parent) || !plainDirectory(dir)
                || !Files.getLastModifiedTime(dir, NOFOLLOW_LINKS).toInstant().isBefore(cutoff)) {
            return false;
        }
        try (var entries = Files.newDirectoryStream(dir)) {
            for (Path file : entries) {
                if (!oldOutput(file, cutoff)) return false;
            }
        }
        return true;
    }

    private boolean oldOutput(Path file, Instant cutoff) throws IOException {
        if (!OUTPUT.matcher(file.getFileName().toString()).matches()) return false;
        var a = Files.readAttributes(file, BasicFileAttributes.class, NOFOLLOW_LINKS);
        return a.isRegularFile() && !a.isSymbolicLink() && !a.isOther()
                && a.lastModifiedTime().toInstant().isBefore(cutoff);
    }

    // Called only after the database recheck. Never recursively traverse children.
    boolean remove(UUID video, UUID attempt, Instant cutoff) throws IOException {
        if (!eligible(video, attempt, cutoff)) return false;
        Path dir = root.resolve(video.toString()).resolve(attempt.toString());
        try (var entries = Files.newDirectoryStream(dir)) {
            for (Path file : entries) {
                if (!plainDirectory(dir) || !oldOutput(file, cutoff)) return false;
                Files.delete(file);
            }
        }
        Files.delete(dir);
        return true;
    }
}
