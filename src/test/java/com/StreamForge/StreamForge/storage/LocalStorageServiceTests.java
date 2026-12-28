package com.StreamForge.StreamForge.storage;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.ByteArrayInputStream;
import java.io.FileNotFoundException;
import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;

class LocalStorageServiceTests {

    @TempDir
    Path tempDir;

    private StorageService storageService;

    private final byte[] testData = {10, 20, 30, 40, 50};

    @BeforeEach
    void setup() throws IOException {

        storageService =
                new LocalStorageService(tempDir.toString());
    }

    @Test
    void shouldStoreFile() throws IOException {

        String key = storageService.store(
                new ByteArrayInputStream(testData),
                "mp4"
        );

        assertNotNull(key);
        assertTrue(key.endsWith(".mp4"));
        assertTrue(Files.isRegularFile(tempDir.resolve(key)));
    }

    @Test
    void shouldLoadStoredFile() throws IOException {

        String key = storageService.store(
                new ByteArrayInputStream(testData),
                "mp4"
        );

        try (InputStream input =
                     storageService.load(key).getInputStream()) {

            assertArrayEquals(testData, input.readAllBytes());
        }
    }

    @Test
    void shouldGenerateUniqueKeys() throws IOException {

        String first = storageService.store(
                new ByteArrayInputStream(testData), "mp4"
        );

        String second = storageService.store(
                new ByteArrayInputStream(testData), "mp4"
        );

        assertNotEquals(first, second);
    }

    @Test
    void shouldRejectUnsupportedExtension() {

        assertThrows(
                IllegalArgumentException.class,
                () -> storageService.store(
                        new ByteArrayInputStream(testData),
                        "exe"
                )
        );
    }

    @Test
    void shouldRejectPathTraversal() {

        assertThrows(
                IOException.class,
                () -> storageService.load("../secret.mp4")
        );

        assertThrows(
                IOException.class,
                () -> storageService.delete("../secret.mp4")
        );
    }

    @Test
    void shouldRejectMissingFile() {

        String missingKey = UUID.randomUUID() + ".mp4";

        assertThrows(
                FileNotFoundException.class,
                () -> storageService.load(missingKey)
        );
    }

    @Test
    void shouldDeleteFile() throws IOException {

        String key = storageService.store(
                new ByteArrayInputStream(testData), "mp4"
        );

        storageService.delete(key);

        assertFalse(Files.exists(tempDir.resolve(key)));

        assertDoesNotThrow(
                () -> storageService.delete(key)
        );
    }

    @Test
    void shouldCleanUpAfterUploadFailure() throws IOException {

        InputStream brokenStream = new InputStream() {

            private boolean firstRead = true;

            @Override
            public int read() throws IOException {

                if (firstRead) {
                    firstRead = false;
                    return 42;
                }

                throw new IOException("Simulated upload failure");
            }
        };

        assertThrows(
                IOException.class,
                () -> storageService.store(brokenStream, "mp4")
        );

        try (var files = Files.list(tempDir)) {

            assertEquals(0L, files.count());
        }
    }
}