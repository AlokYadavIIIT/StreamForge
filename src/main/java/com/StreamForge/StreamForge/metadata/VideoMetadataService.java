package com.StreamForge.StreamForge.metadata;

import java.nio.file.Path;

public interface VideoMetadataService {

    VideoMetadata extractMetadata(Path inputPath);
}