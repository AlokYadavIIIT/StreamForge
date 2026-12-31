package com.StreamForge.StreamForge.processing;

import java.nio.file.Path;

public interface VideoProcessingService {

    Path processVideo(Path inputPath, Path outputDirectory);

}