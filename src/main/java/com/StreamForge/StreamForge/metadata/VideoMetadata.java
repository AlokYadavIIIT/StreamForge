package com.StreamForge.StreamForge.metadata;

public record VideoMetadata(
        long durationMillis,
        int width,
        int height,
        String videoCodec
) {
}