package com.StreamForge.StreamForge.storage;

import org.springframework.core.io.UrlResource;
import org.springframework.stereotype.Service;
import org.springframework.core.io.Resource;

import java.io.FileNotFoundException;
import java.io.InputStream;
import java.io.IOException;
import org.springframework.beans.factory.annotation.Value;
import java.nio.file.Path;
import java.nio.file.Files;
import java.nio.file.StandardCopyOption;
import java.util.UUID;

@Service
public class LocalStorageService implements StorageService {

    private final Path rootLocation;

    public LocalStorageService(
            @Value("${app.storage.location}") String location)
            throws IOException {

        this.rootLocation = Path.of(location)
                .toAbsolutePath()
                .normalize();

        Files.createDirectories(this.rootLocation);
    }

    @Override
    public String store(InputStream inputStream, String extension)
            throws IOException {

        if (!"mp4".equalsIgnoreCase(extension)) {
            throw new IllegalArgumentException("Only MP4 files are allowed");
        }

        String storageKey = UUID.randomUUID() + ".mp4";

        Path destination = resolveSafePath(storageKey);

        Path tempFile = Files.createTempFile(
                rootLocation, "upload-", ".part"
        );

        try {
            Files.copy(inputStream, tempFile,
                    StandardCopyOption.REPLACE_EXISTING);

            Files.move(tempFile, destination);

            return storageKey;

        } catch (IOException e) {

            try {
                Files.deleteIfExists(tempFile);
            } catch (IOException cleanupError) {
                e.addSuppressed(cleanupError);
            }

            throw e;
        }
    }

    @Override
    public Resource load(String storageKey) throws IOException {

        Path filePath = resolveSafePath(storageKey);

        Resource resource = new UrlResource(filePath.toUri());

        if (!resource.exists() || !resource.isReadable()
                || !Files.isRegularFile(filePath)) {

            throw new FileNotFoundException("Video file not found");
        }

        return resource;
    }

    @Override
    public void delete(String storageKey) throws IOException {

        Path filePath = resolveSafePath(storageKey);

        Files.deleteIfExists(filePath);
    }

    private Path resolveSafePath(String storageKey) throws IOException {

        if (storageKey == null ||
                !storageKey.matches(
                        "[0-9a-fA-F]{8}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{12}\\.mp4")) {

            throw new IOException("Invalid storage key");
        }

        Path filePath = rootLocation.resolve(storageKey).normalize();

        if (!filePath.startsWith(rootLocation)
                || Files.isSymbolicLink(filePath)) {

            throw new IOException("Invalid storage path");
        }

        return filePath;
    }
}