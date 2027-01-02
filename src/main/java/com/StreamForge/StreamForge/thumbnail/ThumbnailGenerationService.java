package com.StreamForge.StreamForge.thumbnail;

import java.nio.file.Path;

public interface ThumbnailGenerationService {

    Path generateThumbnail(
            Path inputPath,
            Path outputDirectory,
            long durationMillis
    );
}