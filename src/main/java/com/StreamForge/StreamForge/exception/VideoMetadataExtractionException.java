package com.StreamForge.StreamForge.exception;

public class VideoMetadataExtractionException
        extends RuntimeException {

    public VideoMetadataExtractionException(String message) {
        super(message);
    }

    public VideoMetadataExtractionException(
            String message,
            Throwable cause
    ) {
        super(message, cause);
    }
}