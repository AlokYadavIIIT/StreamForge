package com.StreamForge.StreamForge.storage;

import java.io.InputStream;
import java.io.IOException;
import org.springframework.core.io.Resource;

public interface StorageService {

    String store(InputStream inputStream, String extension)
            throws IOException;

    Resource load(String storageKey)
            throws IOException;

    void delete(String storageKey)
            throws IOException;
}